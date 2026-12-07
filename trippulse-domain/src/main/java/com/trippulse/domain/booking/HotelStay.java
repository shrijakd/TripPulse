package com.trippulse.domain.booking;

import com.trippulse.domain.shared.ItemId;
import com.trippulse.domain.shared.LocationCode;
import com.trippulse.domain.shared.Preconditions;
import com.trippulse.domain.shared.SupplierId;
import com.trippulse.domain.shared.TimeWindow;

/** A hotel stay. The window runs from check-in to check-out. */
public record HotelStay(
        ItemId id,
        SupplierId supplierId,
        String name,
        LocationCode location,
        TimeWindow window,
        String supplierReference) implements ItineraryItem {

    public HotelStay {
        Preconditions.requireNonNull(id, "id");
        Preconditions.requireNonNull(supplierId, "supplierId");
        Preconditions.requireNonBlank(name, "name");
        Preconditions.requireNonNull(location, "location");
        Preconditions.requireNonNull(window, "window");
        supplierReference = supplierReference == null ? "" : supplierReference;
    }

    @Override
    public ItemType type() {
        return ItemType.HOTEL;
    }
}
