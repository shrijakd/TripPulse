package com.trippulse.domain.shared;

/** Identity of a supplier: airline, hotel, tour operator, guide agency or coach company. */
public record SupplierId(String value) {

    public SupplierId {
        Preconditions.requireNonBlank(value, "supplierId");
        Preconditions.require(!value.contains(":"), "supplierId must not contain ':' (reserved for impact keys)");
    }

    public static SupplierId of(String value) {
        return new SupplierId(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
