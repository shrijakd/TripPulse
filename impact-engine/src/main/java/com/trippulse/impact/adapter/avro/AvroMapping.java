package com.trippulse.impact.adapter.avro;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.common.TimeWindow;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.booking.BookingStatus;
import com.trippulse.domain.booking.CoachTransfer;
import com.trippulse.domain.booking.Customer;
import com.trippulse.domain.booking.FlightSegment;
import com.trippulse.domain.booking.GuideAssignment;
import com.trippulse.domain.booking.HotelStay;
import com.trippulse.domain.booking.ItineraryItem;
import com.trippulse.domain.booking.TourSlot;
import com.trippulse.domain.disruption.AlertLevel;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.impact.AffectedItem;
import com.trippulse.domain.impact.ImpactAssessment;
import com.trippulse.domain.shared.BookingId;
import com.trippulse.domain.shared.CustomerId;
import com.trippulse.domain.shared.DisruptionId;
import com.trippulse.domain.shared.FlightNumber;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.domain.shared.ItemId;
import com.trippulse.domain.shared.LocationCode;
import com.trippulse.domain.shared.SupplierId;
import com.trippulse.impact.application.BookingImpact;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Wire format to domain and back. The only place that knows both.
 *
 * <p>Mapping is strict: a value the domain cannot represent (an UNKNOWN enum symbol from a newer
 * producer, an invalid flight number, a scope that does not match the type) throws
 * {@link IllegalArgumentException}, and the caller dead-letters the record. The one lenient
 * case is an itinerary item of a kind this engine does not know yet: it is skipped, so the rest
 * of the trip is still protected.
 */
public final class AvroMapping {

    private AvroMapping() {
    }

    public static Disruption toDomain(DisruptionEvent e) {
        return new Disruption(
                DisruptionId.of(e.getEventId()),
                e.getSourceEventId(),
                known(DisruptionType.class, e.getType().name(), "disruption type"),
                known(DisruptionSource.class, e.getSource().name(), "disruption source"),
                ImpactKey.parse(e.getScope().getKey()),
                AlertLevel.valueOf(e.getAlertLevel().name()),
                window(e.getWindow()),
                Duration.ofMinutes(e.getDelayMinutes()),
                e.getDescription(),
                e.getOccurredAt());
    }

    public static Booking toDomain(BookingItinerary b) {
        List<ItineraryItem> items = new ArrayList<>(b.getItems().size());
        for (com.trippulse.avro.booking.ItineraryItem item : b.getItems()) {
            ItineraryItem mapped = item(item);
            if (mapped != null) {
                items.add(mapped);
            }
        }
        return new Booking(
                BookingId.of(b.getBookingId()),
                new Customer(CustomerId.of(b.getCustomer().getCustomerId()), b.getCustomer().getDisplayName(),
                        b.getCustomer().getPreferredLanguage()),
                BookingStatus.valueOf(b.getStatus().name()),
                items,
                b.getVersion());
    }

    public static ImpactedBooking toAvro(BookingImpact impact) {
        ImpactAssessment a = impact.assessment();
        Disruption d = impact.episode().effective();
        return ImpactedBooking.newBuilder()
                .setImpactId(impact.impactId())
                .setBookingId(a.bookingId().value())
                .setBookingVersion(impact.bookingVersion())
                .setDisruptionId(d.id().value())
                .setDisruptionType(com.trippulse.avro.common.DisruptionType.valueOf(d.type().name()))
                .setImpactKey(d.scope().value())
                .setAlertLevel(com.trippulse.avro.common.AlertLevel.valueOf(d.level().name()))
                .setDisruptionWindow(window(d.window()))
                .setAffectedItems(a.affectedItems().stream().map(i -> affectedItem(i, impact.booking())).toList())
                .setSeverityScore(a.severity().value())
                .setSeverityBand(com.trippulse.avro.common.SeverityBand.valueOf(a.severity().band().name()))
                .setScoreFactors(a.severity().factors())
                .setMergedAlertCount(impact.episode().alertCount())
                .setDisruptionIngestedAt(impact.episode().effectiveIngestedAt())
                .setAssessedAt(a.assessedAt())
                .setCustomer(com.trippulse.avro.common.CustomerRef.newBuilder()
                        .setCustomerId(impact.booking().customer().id().value())
                        .setDisplayName(impact.booking().customer().displayName())
                        .setPreferredLanguage(impact.booking().customer().preferredLanguage())
                        .build())
                .build();
    }

    public static com.trippulse.domain.shared.TimeWindow window(TimeWindow w) {
        return com.trippulse.domain.shared.TimeWindow.of(w.getStart(), w.getEnd());
    }

    static TimeWindow window(com.trippulse.domain.shared.TimeWindow w) {
        return TimeWindow.newBuilder().setStart(w.start()).setEnd(w.end()).build();
    }

    private static ItineraryItem item(com.trippulse.avro.booking.ItineraryItem i) {
        ItemId id = ItemId.of(i.getItemId());
        SupplierId supplier = SupplierId.of(i.getSupplierId());
        LocationCode location = LocationCode.of(i.getLocationCode());
        com.trippulse.domain.shared.TimeWindow window = window(i.getWindow());
        String ref = i.getSupplierReference();
        return switch (i.getItemType()) {
            case FLIGHT -> new FlightSegment(id, supplier, FlightNumber.of(required(i.getFlightNumber(), "flightNumber", id)),
                    location, LocationCode.of(required(i.getDestinationCode(), "destinationCode", id)), window, ref);
            case HOTEL -> new HotelStay(id, supplier, i.getName(), location, window, ref);
            case TOUR -> new TourSlot(id, supplier, i.getName(), location, window, ref);
            case GUIDE -> new GuideAssignment(id, supplier, i.getName(), location, window, ref);
            case COACH -> new CoachTransfer(id, supplier, i.getName(), location, window, ref);
            case UNKNOWN -> null;
        };
    }

    private static com.trippulse.avro.impact.AffectedItem affectedItem(AffectedItem a, Booking booking) {
        ItineraryItem item = booking.item(a.itemId())
                .orElseThrow(() -> new IllegalStateException("affected item " + a.itemId() + " not in " + booking.id()));
        return com.trippulse.avro.impact.AffectedItem.newBuilder()
                .setItemId(a.itemId().value())
                .setItemType(com.trippulse.avro.common.ItemType.valueOf(a.itemType().name()))
                .setWindow(window(a.window()))
                .setImpactKind(com.trippulse.avro.impact.ImpactKind.valueOf(a.kind().name()))
                .setReason(a.reason())
                .setSupplierId(item.supplierId().value())
                .setName(item.name())
                .setLocationCode(item.location().value())
                .setSupplierReference(item.supplierReference())
                .setAvailableFrom(a.availableFrom())
                .build();
    }

    private static String required(String value, String field, ItemId item) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("flight item " + item + " has no " + field);
        }
        return value;
    }

    private static <E extends Enum<E>> E known(Class<E> type, String name, String what) {
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unsupported " + what + " " + name, e);
        }
    }
}
