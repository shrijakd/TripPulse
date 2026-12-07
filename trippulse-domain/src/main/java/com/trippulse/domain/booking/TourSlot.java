package com.trippulse.domain.booking;

import com.trippulse.domain.shared.ItemId;
import com.trippulse.domain.shared.LocationCode;
import com.trippulse.domain.shared.Preconditions;
import com.trippulse.domain.shared.SupplierId;
import com.trippulse.domain.shared.TimeWindow;

/** A timed tour or activity slot. Time-bound and usually non-refundable, so it scores high when hit. */
public record TourSlot(
        ItemId id,
        SupplierId supplierId,
        String name,
        LocationCode location,
        TimeWindow window,
        String supplierReference) implements ItineraryItem {

    public TourSlot {
        Preconditions.requireNonNull(id, "id");
        Preconditions.requireNonNull(supplierId, "supplierId");
        Preconditions.requireNonBlank(name, "name");
        Preconditions.requireNonNull(location, "location");
        Preconditions.requireNonNull(window, "window");
        supplierReference = supplierReference == null ? "" : supplierReference;
    }

    @Override
    public ItemType type() {
        return ItemType.TOUR;
    }
}
