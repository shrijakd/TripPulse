package com.trippulse.supplier.domain;

import java.util.Locale;

/**
 * The supplier kinds TripPulse can rebook. Flights are not here: when a flight is disrupted the
 * airline re-accommodates the traveller, and TripPulse rebooks everything that depends on it.
 *
 * <p>Each type gets its own circuit breaker, retry and bulkhead, so a tour operator outage never
 * stops hotel rebookings.
 */
public enum SupplierType {
    HOTEL('H'),
    TOUR('T'),
    GUIDE('G'),
    COACH('C');

    private final char code;

    SupplierType(char code) {
        this.code = code;
    }

    /** One letter, used inside offer ids. */
    public char code() {
        return code;
    }

    /** Resilience4j instance name and URL path segment: {@code hotel}, {@code tour} ... */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Parses a URL path segment such as {@code tour} (case-insensitive). */
    public static SupplierType fromPath(String value) {
        if (value != null) {
            for (SupplierType type : values()) {
                if (type.name().equalsIgnoreCase(value.trim())) {
                    return type;
                }
            }
        }
        throw new IllegalArgumentException("unknown supplier type '" + value + "', expected one of hotel, tour, guide, coach");
    }

    static SupplierType fromCode(char code) {
        for (SupplierType type : values()) {
            if (type.code == code) {
                return type;
            }
        }
        throw new IllegalArgumentException("unknown supplier type code '" + code + "'");
    }
}
