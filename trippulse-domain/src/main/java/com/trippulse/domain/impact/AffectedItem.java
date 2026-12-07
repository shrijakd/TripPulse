package com.trippulse.domain.impact;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.booking.ItineraryItem;
import com.trippulse.domain.shared.ItemId;
import com.trippulse.domain.shared.Preconditions;
import com.trippulse.domain.shared.TimeWindow;

import java.time.Instant;
import java.util.Optional;

/**
 * One itinerary item a disruption reaches, and why.
 *
 * @param reason        a factual, human-readable explanation. It is shown to agents and is one of
 *                      the only facts the AI message writer may cite, so it must never contain guesses.
 * @param availableFrom the earliest time the item can start again: the traveller's late arrival
 *                      plus the connection buffer (knock-on), or the end of the disruption (a
 *                      directly hit hotel, tour, guide or coach). {@code null} for a directly hit
 *                      flight: re-accommodating a flight is the airline's job, not TripPulse's.
 *                      The rebooking orchestrator looks for alternatives from this time on.
 */
public record AffectedItem(ItemId itemId, ItemType itemType, TimeWindow window, ImpactKind kind, String reason,
                           Instant availableFrom) {

    public AffectedItem {
        Preconditions.requireNonNull(itemId, "itemId");
        Preconditions.requireNonNull(itemType, "itemType");
        Preconditions.requireNonNull(window, "window");
        Preconditions.requireNonNull(kind, "kind");
        Preconditions.requireNonBlank(reason, "reason");
    }

    /** An affected item with no known resume time. */
    public AffectedItem(ItemId itemId, ItemType itemType, TimeWindow window, ImpactKind kind, String reason) {
        this(itemId, itemType, window, kind, reason, null);
    }

    public Optional<Instant> resumeTime() {
        return Optional.ofNullable(availableFrom);
    }

    static AffectedItem direct(ItineraryItem item, String reason, Instant availableFrom) {
        return new AffectedItem(item.id(), item.type(), item.window(), ImpactKind.DIRECT, reason, availableFrom);
    }

    static AffectedItem knockOn(ItineraryItem item, String reason, Instant availableFrom) {
        return new AffectedItem(item.id(), item.type(), item.window(), ImpactKind.KNOCK_ON, reason, availableFrom);
    }
}
