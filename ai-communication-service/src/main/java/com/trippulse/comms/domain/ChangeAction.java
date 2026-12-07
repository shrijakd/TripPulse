package com.trippulse.comms.domain;

/** What happened to one itinerary item. */
public enum ChangeAction {
    UNCHANGED,
    REPLACED,
    RESCHEDULED,
    CANCELLED;

    /** REPLACED and RESCHEDULED give the customer something new to be told about. */
    public boolean hasNewArrangement() {
        return this == REPLACED || this == RESCHEDULED;
    }
}
