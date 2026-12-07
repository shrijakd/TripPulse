package com.trippulse.orchestrator.adapter.in.kafka;

import com.trippulse.avro.impact.AffectedItem;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.impact.ImpactKind;
import com.trippulse.domain.impact.SeverityBand;
import com.trippulse.domain.shared.TimeWindow;
import com.trippulse.orchestrator.domain.CustomerInfo;
import com.trippulse.orchestrator.domain.ImpactedItem;
import com.trippulse.orchestrator.domain.ItemSnapshot;
import com.trippulse.orchestrator.domain.RebookingRequest;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * ImpactedBooking (wire) to RebookingRequest (domain). Strict on what the saga relies on: an unknown
 * disruption type or severity throws and the record is dead-lettered. Lenient on item kinds: an
 * item type this service does not know yet is skipped, the rest of the trip is still handled.
 */
public final class ImpactMapping {

    private ImpactMapping() {
    }

    /**
     * @param recordTimestamp the {@code bookings.impacted} record's timestamp. The impact engine stamps
     *                        it with the timestamp of the record that triggered the assessment (the
     *                        alert, or the booking change), so it tells a fresh booking hitting an old
     *                        closure apart from a fresh alert. Null when unknown.
     */
    public static RebookingRequest toRequest(ImpactedBooking b, String correlationId, Instant recordTimestamp) {
        List<ImpactedItem> items = new ArrayList<>(b.getAffectedItems().size());
        for (AffectedItem a : b.getAffectedItems()) {
            if (a.getItemType() == com.trippulse.avro.common.ItemType.UNKNOWN) {
                continue;
            }
            ItemSnapshot item = new ItemSnapshot(a.getItemId(), ItemType.valueOf(a.getItemType().name()),
                    a.getSupplierId(), a.getName(), a.getLocationCode(), window(a.getWindow()), a.getSupplierReference());
            items.add(new ImpactedItem(item, ImpactKind.valueOf(a.getImpactKind().name()), a.getReason(), a.getAvailableFrom()));
        }
        var customer = b.getCustomer() == null
                ? CustomerInfo.UNKNOWN
                : new CustomerInfo(b.getCustomer().getCustomerId(), b.getCustomer().getDisplayName(),
                b.getCustomer().getPreferredLanguage());
        return new RebookingRequest(
                b.getImpactId(),
                b.getBookingId(),
                b.getBookingVersion(),
                b.getDisruptionId(),
                known(DisruptionType.class, b.getDisruptionType().name(), "disruption type"),
                b.getImpactKey(),
                window(b.getDisruptionWindow()),
                SeverityBand.valueOf(b.getSeverityBand().name()),
                b.getSeverityScore(),
                customer,
                items,
                b.getDisruptionIngestedAt(),
                b.getAssessedAt(),
                correlationId,
                recordTimestamp);
    }

    private static TimeWindow window(com.trippulse.avro.common.TimeWindow w) {
        return new TimeWindow(w.getStart(), w.getEnd());
    }

    private static <E extends Enum<E>> E known(Class<E> type, String symbol, String what) {
        try {
            return Enum.valueOf(type, symbol);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unsupported " + what + " " + symbol, e);
        }
    }
}
