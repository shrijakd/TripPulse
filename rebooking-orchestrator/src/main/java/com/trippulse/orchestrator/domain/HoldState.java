package com.trippulse.orchestrator.domain;

/** Where a replacement stands with its supplier. */
public enum HoldState {
    NONE,
    HELD,
    CONFIRMED,
    RELEASED;

    /** Holds the compensation must undo. */
    public boolean isOutstanding() {
        return this == HELD || this == CONFIRMED;
    }
}
