package com.trippulse.orchestrator.domain;

import com.trippulse.domain.booking.ItemType;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * The rebooking policy: for each affected item, whether to act, what to search for, and how to
 * rank what the suppliers offer. Pure: the executor does the supplier calls.
 *
 * <ul>
 *   <li>Flights are left alone. The airline re-accommodates; TripPulse fixes what depends on them.</li>
 *   <li>An item that starts after the traveller is available again is still fine.</li>
 *   <li>Otherwise search from {@code availableFrom}: same supplier first (rescheduled), then any
 *       other (replaced). Hotels keep their check-out; other items keep their duration.</li>
 *   <li>No offer at all: the item is cancelled, which always needs an agent's approval.</li>
 * </ul>
 */
public final class ChangePlanner {

    /** What to do before talking to suppliers. */
    public sealed interface Decision permits Keep, Search {
    }

    public record Keep(PlannedChange change) implements Decision {
    }

    public record Search(ItemSnapshot current, ItemType type, String locationCode, String preferredSupplierId,
                         Instant desiredStart, Instant desiredEnd, Instant earliestStart, Instant latestStart)
            implements Decision {
    }

    private final Duration searchHorizon;
    private final int candidatesPerItem;

    public ChangePlanner(Duration searchHorizon, int candidatesPerItem) {
        if (searchHorizon.isNegative() || searchHorizon.isZero()) {
            throw new IllegalArgumentException("searchHorizon must be positive");
        }
        if (candidatesPerItem < 1) {
            throw new IllegalArgumentException("candidatesPerItem must be at least 1");
        }
        this.searchHorizon = searchHorizon;
        this.candidatesPerItem = candidatesPerItem;
    }

    /**
     * @param current the orchestrator's record of the item if an earlier saga changed it, else null
     */
    public Decision decide(ImpactedItem impacted, CurrentItem current) {
        ItemSnapshot item = current == null ? impacted.item() : current.item();
        if (item.type() == ItemType.FLIGHT) {
            return new Keep(PlannedChange.unchanged(item, "the airline re-accommodates flights"));
        }
        if (current != null && current.cancelled()) {
            return new Keep(PlannedChange.unchanged(item, "already cancelled by an earlier rebooking"));
        }
        if (impacted.resumeTime().isEmpty()) {
            return new Keep(PlannedChange.unchanged(item, "no resume time given"));
        }
        Instant availableFrom = impacted.availableFrom();
        if (!availableFrom.isAfter(item.window().start())) {
            return new Keep(PlannedChange.unchanged(item, "still reachable: starts " + item.window().start()
                    + ", traveller available from " + availableFrom));
        }
        return new Search(item, item.type(), item.locationCode(), item.supplierId(), item.window().start(),
                item.window().end(), availableFrom, availableFrom.plus(searchHorizon));
    }

    /** Turns supplier offers into the planned change: best candidates first, or a cancellation. */
    public PlannedChange plan(Search search, List<Candidate> offers) {
        Objects.requireNonNull(offers, "offers");
        List<Candidate> ranked = offers.stream()
                .filter(c -> !c.window().start().isBefore(search.earliestStart()))
                .sorted(Comparator
                        .comparing((Candidate c) -> !c.supplierId().equals(search.preferredSupplierId()))
                        .thenComparing(c -> c.window().start()))
                .limit(candidatesPerItem)
                .toList();
        if (ranked.isEmpty()) {
            return PlannedChange.cancelled(search.current(), "no alternative available from " + search.earliestStart());
        }
        return PlannedChange.move(search.current(), ranked, "traveller available from " + search.earliestStart());
    }
}
