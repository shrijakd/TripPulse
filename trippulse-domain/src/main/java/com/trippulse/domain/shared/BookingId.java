package com.trippulse.domain.shared;

/** Identity of a customer booking (one trip, many itinerary items). */
public record BookingId(String value) {

    public BookingId {
        Preconditions.requireNonBlank(value, "bookingId");
    }

    public static BookingId of(String value) {
        return new BookingId(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
