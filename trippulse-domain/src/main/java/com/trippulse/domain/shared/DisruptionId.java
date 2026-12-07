package com.trippulse.domain.shared;

/** Identity assigned to a disruption when it is ingested. Also its idempotency key downstream. */
public record DisruptionId(String value) {

    public DisruptionId {
        Preconditions.requireNonBlank(value, "disruptionId");
    }

    public static DisruptionId of(String value) {
        return new DisruptionId(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
