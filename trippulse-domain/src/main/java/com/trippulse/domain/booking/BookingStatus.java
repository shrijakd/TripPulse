package com.trippulse.domain.booking;

public enum BookingStatus {
    CONFIRMED,
    DISRUPTED,
    REBOOKING,
    REBOOKED,
    CANCELLED,
    COMPLETED;

    /** Only live trips can be disrupted. Cancelled or completed trips are ignored by the engine. */
    public boolean isActive() {
        return this != CANCELLED && this != COMPLETED;
    }
}
