package com.trippulse.domain.booking;

import com.trippulse.domain.shared.BookingId;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.domain.shared.ItemId;
import com.trippulse.domain.shared.Preconditions;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A customer's trip: an ordered list of itinerary items.
 *
 * @param version monotonically increasing version from the booking system. Consumers keep the
 *                highest version they have seen and drop older updates that arrive out of order.
 */
public record Booking(
        BookingId id,
        Customer customer,
        BookingStatus status,
        List<ItineraryItem> items,
        long version) {

    private static final Comparator<ItineraryItem> CHRONOLOGICAL =
            Comparator.comparing((ItineraryItem i) -> i.window().start()).thenComparing(i -> i.id().value());

    public Booking {
        Preconditions.requireNonNull(id, "id");
        Preconditions.requireNonNull(customer, "customer");
        Preconditions.requireNonNull(status, "status");
        Preconditions.requireNonNull(items, "items");
        Preconditions.require(!items.isEmpty(), "booking " + id + " must have at least one item");
        Preconditions.require(version >= 0, "version must be >= 0");

        Set<ItemId> seen = new HashSet<>();
        for (ItineraryItem item : items) {
            Preconditions.requireNonNull(item, "item");
            Preconditions.require(seen.add(item.id()), "duplicate item id " + item.id() + " in booking " + id);
        }
        items = items.stream().sorted(CHRONOLOGICAL).toList();
    }

    public boolean isActive() {
        return status.isActive();
    }

    /** Union of every item's impact keys: the keys under which this booking is indexed. */
    public Set<ImpactKey> impactKeys() {
        return items.stream()
                .flatMap(i -> i.impactKeys().stream())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    public Optional<ItineraryItem> item(ItemId itemId) {
        return items.stream().filter(i -> i.id().equals(itemId)).findFirst();
    }
}
