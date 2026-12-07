package com.trippulse.domain.shared;

public record CustomerId(String value) {

    public CustomerId {
        Preconditions.requireNonBlank(value, "customerId");
    }

    public static CustomerId of(String value) {
        return new CustomerId(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
