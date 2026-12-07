package com.trippulse.comms.domain;

import java.util.Objects;

/**
 * One itinerary item in the outcome. The {@code new*} fields are set only when {@link #action()}
 * has a new arrangement (REPLACED or RESCHEDULED).
 */
public record ItemChange(
        String itemId,
        String itemType,
        ChangeAction action,
        String originalSupplierId,
        String originalName,
        Window originalWindow,
        String newSupplierId,
        String newName,
        Window newWindow,
        String newReference) {

    public ItemChange {
        Objects.requireNonNull(itemId, "itemId");
        Objects.requireNonNull(itemType, "itemType");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(originalName, "originalName");
        Objects.requireNonNull(originalWindow, "originalWindow");
        if (action.hasNewArrangement() && (newName == null || newWindow == null)) {
            throw new IllegalArgumentException(action + " item " + itemId + " needs a new name and window");
        }
    }
}
