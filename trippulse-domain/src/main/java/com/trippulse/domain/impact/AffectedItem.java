package com.trippulse.domain.impact;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.booking.ItineraryItem;
import com.trippulse.domain.shared.ItemId;
import com.trippulse.domain.shared.Preconditions;
import com.trippulse.domain.shared.TimeWindow;

/**
 * One itinerary item a disruption reaches, and why.
 *
 * @param reason a factual, human-readable explanation. It is shown to agents and is one of the only
 *               facts the AI message writer may cite, so it must never contain guesses.
 */
public record AffectedItem(ItemId itemId, ItemType itemType, TimeWindow window, ImpactKind kind, String reason) {

    public AffectedItem {
        Preconditions.requireNonNull(itemId, "itemId");
        Preconditions.requireNonNull(itemType, "itemType");
        Preconditions.requireNonNull(window, "window");
        Preconditions.requireNonNull(kind, "kind");
        Preconditions.requireNonBlank(reason, "reason");
    }

    static AffectedItem direct(ItineraryItem item, String reason) {
        return new AffectedItem(item.id(), item.type(), item.window(), ImpactKind.DIRECT, reason);
    }

    static AffectedItem knockOn(ItineraryItem item, String reason) {
        return new AffectedItem(item.id(), item.type(), item.window(), ImpactKind.KNOCK_ON, reason);
    }
}
