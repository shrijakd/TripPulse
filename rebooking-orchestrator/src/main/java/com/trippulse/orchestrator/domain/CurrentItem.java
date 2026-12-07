package com.trippulse.orchestrator.domain;

import java.util.Objects;

/**
 * The orchestrator's own record of an item after an earlier saga changed it. The impact engine
 * assesses the booking as it was published, which does not include rebookings TripPulse made, so a
 * second impact on the same trip must start from this, not from the impact's copy.
 */
public record CurrentItem(ItemSnapshot item, boolean cancelled, String lastSagaId) {

    public CurrentItem {
        Objects.requireNonNull(item, "item");
    }
}
