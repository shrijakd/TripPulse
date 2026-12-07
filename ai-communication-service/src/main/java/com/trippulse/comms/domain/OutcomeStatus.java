package com.trippulse.comms.domain;

/** Mirrors RebookingOutcomeStatus. The saga is all-or-nothing: only REBOOKED changed the trip. */
public enum OutcomeStatus {
    REBOOKED,
    ROLLED_BACK,
    MANUAL_REVIEW,
    REJECTED,
    NO_ACTION_NEEDED;

    public boolean changedTheTrip() {
        return this == REBOOKED;
    }
}
