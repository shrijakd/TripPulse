package com.trippulse.domain.shared;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/**
 * The join key between disruptions and bookings.
 *
 * <p>A disruption has exactly one scope (a flight on a date, a location, or a supplier). A booking
 * item exposes every key it could be hit through. The impact engine re-keys both streams by this
 * string, so the Kafka Streams join is a plain key lookup and co-partitioning is guaranteed.
 *
 * <p>String forms: {@code FLT:BA0117:2026-12-07}, {@code LOC:LHR}, {@code SUP:HTL-ROMA-01}.
 * Flight dates are the UTC date of scheduled departure, on both sides of the join.
 */
public sealed interface ImpactKey permits ImpactKey.Flight, ImpactKey.Location, ImpactKey.Supplier {

    String FLIGHT_PREFIX = "FLT";
    String LOCATION_PREFIX = "LOC";
    String SUPPLIER_PREFIX = "SUP";

    /** Canonical string form, used as the Kafka record key. */
    String value();

    ScopeType scopeType();

    static ImpactKey parse(String raw) {
        Preconditions.requireNonBlank(raw, "impactKey");
        String[] parts = raw.split(":", -1);
        try {
            return switch (parts[0]) {
                case FLIGHT_PREFIX -> {
                    Preconditions.require(parts.length == 3, "flight key needs 3 parts: " + raw);
                    yield new Flight(FlightNumber.of(parts[1]), LocalDate.parse(parts[2]));
                }
                case LOCATION_PREFIX -> {
                    Preconditions.require(parts.length == 2, "location key needs 2 parts: " + raw);
                    yield new Location(LocationCode.of(parts[1]));
                }
                case SUPPLIER_PREFIX -> {
                    Preconditions.require(parts.length == 2, "supplier key needs 2 parts: " + raw);
                    yield new Supplier(SupplierId.of(parts[1]));
                }
                default -> throw new IllegalArgumentException("unknown impact key prefix: " + raw);
            };
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("invalid date in impact key: " + raw, e);
        }
    }

    static Flight flight(FlightNumber flightNumber, LocalDate departureDateUtc) {
        return new Flight(flightNumber, departureDateUtc);
    }

    static Location location(LocationCode code) {
        return new Location(code);
    }

    static Supplier supplier(SupplierId supplierId) {
        return new Supplier(supplierId);
    }

    record Flight(FlightNumber flightNumber, LocalDate departureDateUtc) implements ImpactKey {
        public Flight {
            Preconditions.requireNonNull(flightNumber, "flightNumber");
            Preconditions.requireNonNull(departureDateUtc, "departureDateUtc");
        }

        @Override
        public String value() {
            return FLIGHT_PREFIX + ":" + flightNumber + ":" + departureDateUtc;
        }

        @Override
        public ScopeType scopeType() {
            return ScopeType.FLIGHT;
        }
    }

    record Location(LocationCode code) implements ImpactKey {
        public Location {
            Preconditions.requireNonNull(code, "code");
        }

        @Override
        public String value() {
            return LOCATION_PREFIX + ":" + code;
        }

        @Override
        public ScopeType scopeType() {
            return ScopeType.LOCATION;
        }
    }

    record Supplier(SupplierId supplierId) implements ImpactKey {
        public Supplier {
            Preconditions.requireNonNull(supplierId, "supplierId");
        }

        @Override
        public String value() {
            return SUPPLIER_PREFIX + ":" + supplierId;
        }

        @Override
        public ScopeType scopeType() {
            return ScopeType.SUPPLIER;
        }
    }
}
