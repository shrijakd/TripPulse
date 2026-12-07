package com.trippulse.orchestrator.domain;

/** What the saga does with one affected item. */
public enum ChangeAction {
    /** Left as it is (a flight, or an item that is still reachable). */
    UNCHANGED,
    /** Moved to another supplier. */
    REPLACED,
    /** Same supplier, new time. */
    RESCHEDULED,
    /** No alternative exists: the item is dropped (needs approval). */
    CANCELLED;

    public boolean changesTheTrip() {
        return this != UNCHANGED;
    }

    public boolean needsHold() {
        return this == REPLACED || this == RESCHEDULED;
    }
}
