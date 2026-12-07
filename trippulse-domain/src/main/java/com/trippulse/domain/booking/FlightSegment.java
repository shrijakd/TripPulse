package com.trippulse.domain.booking;

import com.trippulse.domain.shared.FlightNumber;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.domain.shared.ItemId;
import com.trippulse.domain.shared.LocationCode;
import com.trippulse.domain.shared.Preconditions;
import com.trippulse.domain.shared.SupplierId;
import com.trippulse.domain.shared.TimeWindow;

import java.time.ZoneOffset;
import java.util.Set;

/** A single flight leg. The window runs from scheduled departure to scheduled arrival. */
public record FlightSegment(
        ItemId id,
        SupplierId supplierId,
        FlightNumber flightNumber,
        LocationCode origin,
        LocationCode destination,
        TimeWindow window,
        String supplierReference) implements ItineraryItem {

    public FlightSegment {
        Preconditions.requireNonNull(id, "id");
        Preconditions.requireNonNull(supplierId, "supplierId");
        Preconditions.requireNonNull(flightNumber, "flightNumber");
        Preconditions.requireNonNull(origin, "origin");
        Preconditions.requireNonNull(destination, "destination");
        Preconditions.requireNonNull(window, "window");
        Preconditions.require(!origin.equals(destination), "origin and destination must differ");
        supplierReference = supplierReference == null ? "" : supplierReference;
    }

    @Override
    public ItemType type() {
        return ItemType.FLIGHT;
    }

    @Override
    public String name() {
        return flightNumber + " " + origin + "-" + destination;
    }

    @Override
    public LocationCode location() {
        return origin;
    }

    /** A flight is hit by its own flight key, both airports and its airline. */
    @Override
    public Set<ImpactKey> impactKeys() {
        return Set.of(
                ImpactKey.flight(flightNumber, window.start().atZone(ZoneOffset.UTC).toLocalDate()),
                ImpactKey.location(origin),
                ImpactKey.location(destination),
                ImpactKey.supplier(supplierId));
    }
}
