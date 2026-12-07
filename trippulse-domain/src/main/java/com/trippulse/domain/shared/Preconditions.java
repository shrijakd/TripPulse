package com.trippulse.domain.shared;

import java.util.Objects;

/** Small guard helpers so value objects reject invalid state at construction time. */
public final class Preconditions {

    private Preconditions() {
    }

    public static String requireNonBlank(String value, String name) {
        Objects.requireNonNull(value, () -> name + " must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    public static <T> T requireNonNull(T value, String name) {
        return Objects.requireNonNull(value, () -> name + " must not be null");
    }

    public static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
