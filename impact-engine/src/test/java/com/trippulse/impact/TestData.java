package com.trippulse.impact;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.booking.BookingStatus;
import com.trippulse.avro.booking.ItineraryItem;
import com.trippulse.avro.common.AlertLevel;
import com.trippulse.avro.common.CustomerRef;
import com.trippulse.avro.common.DisruptionType;
import com.trippulse.avro.common.ItemType;
import com.trippulse.avro.common.TimeWindow;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.disruption.DisruptionSource;
import com.trippulse.avro.disruption.ImpactScope;
import com.trippulse.avro.disruption.ScopeType;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.impact.adapter.avro.AvroMapping;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Test fixtures in wire format. The standard trip: London to Rome on 7 Dec 2026.
 * <pre>
 *   F1  BA0548 LHR-FCO   T0+2h    to T0+4h30
 *   C1  coach at FCO     T0+5h    to T0+6h
 *   H1  hotel at FCO     T0+6h    to T0+3d
 *   T1  tour at FCO      T0+8h    to T0+10h
 * </pre>
 */
public final class TestData {

    public static final Instant T0 = Instant.parse("2026-12-07T10:00:00Z");
    public static final String BA0548 = "FLT:BA0548:2026-12-07";
    public static final String AZ0203 = "FLT:AZ0203:2026-12-07";
    public static final String FCO = "LOC:FCO";

    private TestData() {
    }

    public static TimeWindow window(Instant start, Duration length) {
        return TimeWindow.newBuilder().setStart(start).setEnd(start.plus(length)).build();
    }

    public static Instant at(Duration offset) {
        return T0.plus(offset);
    }

    public static Duration hours(double h) {
        return Duration.ofMinutes(Math.round(h * 60));
    }

    // ---- bookings -------------------------------------------------------------------------

    public static BookingItinerary romeTrip(String bookingId, long version) {
        return booking(bookingId, version, BookingStatus.CONFIRMED, romeItems("BA0548"));
    }

    public static List<ItineraryItem> romeItems(String flightNumber) {
        return List.of(
                flight("F1", flightNumber, "LHR", "FCO", at(hours(2)), hours(2.5)),
                item("C1", ItemType.COACH, "COACH-FCO", "Airport transfer", "FCO", at(hours(5)), hours(1)),
                item("H1", ItemType.HOTEL, "HTL-ROMA-01", "Hotel Artemide", "FCO", at(hours(6)), Duration.ofDays(3)),
                item("T1", ItemType.TOUR, "TOUR-FCO-COLOSSEUM", "Colosseum Underground", "FCO", at(hours(8)), hours(2)));
    }

    public static BookingItinerary booking(String bookingId, long version, BookingStatus status, List<ItineraryItem> items) {
        return BookingItinerary.newBuilder()
                .setBookingId(bookingId)
                .setVersion(version)
                .setStatus(status)
                .setCustomer(CustomerRef.newBuilder().setCustomerId("CU-" + bookingId).setDisplayName("Ada Lovelace").build())
                .setItems(items)
                .setUpdatedAt(T0.minus(Duration.ofDays(1)))
                .build();
    }

    public static ItineraryItem flight(String itemId, String flightNumber, String origin, String destination,
                                       Instant departure, Duration length) {
        return ItineraryItem.newBuilder()
                .setItemId(itemId).setItemType(ItemType.FLIGHT).setSupplierId(flightNumber.substring(0, 2))
                .setName(flightNumber + " " + origin + "-" + destination).setLocationCode(origin)
                .setDestinationCode(destination).setFlightNumber(flightNumber)
                .setWindow(window(departure, length)).setSupplierReference("PNR-" + itemId)
                .build();
    }

    public static ItineraryItem item(String itemId, ItemType type, String supplierId, String name, String location,
                                     Instant start, Duration length) {
        return ItineraryItem.newBuilder()
                .setItemId(itemId).setItemType(type).setSupplierId(supplierId).setName(name)
                .setLocationCode(location).setWindow(window(start, length)).setSupplierReference("REF-" + itemId)
                .build();
    }

    // ---- alerts ---------------------------------------------------------------------------

    public static DisruptionEvent delay(String eventId, String flightKey, int minutes, Instant ingestedAt) {
        return alert(eventId, DisruptionType.FLIGHT_DELAY, ScopeType.FLIGHT, flightKey,
                minutes >= 240 ? AlertLevel.CRITICAL : minutes >= 120 ? AlertLevel.HIGH
                        : minutes >= 60 ? AlertLevel.MODERATE : AlertLevel.LOW,
                window(at(hours(2)), Duration.ofMinutes(minutes)), minutes, ingestedAt);
    }

    public static DisruptionEvent closure(String eventId, Instant start, Instant end, Instant ingestedAt) {
        return alert(eventId, DisruptionType.AIRPORT_CLOSURE, ScopeType.LOCATION, FCO, AlertLevel.CRITICAL,
                TimeWindow.newBuilder().setStart(start).setEnd(end).build(), 0, ingestedAt);
    }

    public static DisruptionEvent storm(String eventId, AlertLevel level, Instant ingestedAt) {
        return alert(eventId, DisruptionType.SEVERE_WEATHER, ScopeType.LOCATION, FCO, level,
                window(at(hours(1)), hours(6)), 0, ingestedAt);
    }

    public static DisruptionEvent alert(String eventId, DisruptionType type, ScopeType scopeType, String scopeKey,
                                        AlertLevel level, TimeWindow window, int delayMinutes, Instant ingestedAt) {
        return DisruptionEvent.newBuilder()
                .setEventId(eventId)
                .setSourceEventId("src-" + eventId)
                .setSource(DisruptionSource.SIMULATOR)
                .setType(type)
                .setScope(ImpactScope.newBuilder().setScopeType(scopeType).setKey(scopeKey).build())
                .setAlertLevel(level)
                .setWindow(window)
                .setDelayMinutes(delayMinutes)
                .setDescription(type + " on " + scopeKey)
                .setOccurredAt(ingestedAt.minusSeconds(1))
                .setIngestedAt(ingestedAt)
                .build();
    }

    public static Disruption domain(DisruptionEvent event) {
        return AvroMapping.toDomain(event);
    }
}
