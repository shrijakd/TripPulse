package com.trippulse.domain.shared;

/** Identity of one itinerary item (a flight leg, a hotel stay, a tour slot ...) inside a booking. */
public record ItemId(String value) {

    public ItemId {
        Preconditions.requireNonBlank(value, "itemId");
    }

    public static ItemId of(String value) {
        return new ItemId(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
