package com.trippulse.orchestrator.domain;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.shared.TimeWindow;

import java.util.Objects;

/** An itinerary item as it currently stands: who supplies it, where, when, under which reference. */
public record ItemSnapshot(String itemId, ItemType type, String supplierId, String name, String locationCode,
                           TimeWindow window, String supplierReference) {

    public ItemSnapshot {
        Objects.requireNonNull(itemId, "itemId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(window, "window");
        supplierId = supplierId == null ? "" : supplierId;
        name = name == null ? "" : name;
        locationCode = locationCode == null ? "" : locationCode;
        supplierReference = supplierReference == null ? "" : supplierReference;
    }
}
