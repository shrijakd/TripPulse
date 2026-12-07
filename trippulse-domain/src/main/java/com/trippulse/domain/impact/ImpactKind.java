package com.trippulse.domain.impact;

public enum ImpactKind {
    /** The disruption hits the item itself (the delayed flight, the tour in the storm). */
    DIRECT,
    /** The item is fine but unreachable because an earlier item (a flight) slipped. */
    KNOCK_ON
}
