package com.trippulse.supplier.domain;

/**
 * HELD -> CONFIRMED, HELD -> RELEASED, HELD -> EXPIRED, CONFIRMED -> RELEASED (a cancelled
 * confirmation, used by saga compensation).
 */
public enum HoldStatus {
    HELD,
    CONFIRMED,
    RELEASED,
    EXPIRED;

    /** Counts against the offer's capacity. */
    public boolean occupiesCapacity() {
        return this == HELD || this == CONFIRMED;
    }
}
