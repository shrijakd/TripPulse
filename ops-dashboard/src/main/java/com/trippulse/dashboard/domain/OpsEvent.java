package com.trippulse.dashboard.domain;

import java.time.Instant;
import java.util.List;

/**
 * What the dashboard learns from Kafka, already mapped from Avro. Enum values travel as their
 * names: the dashboard displays them and makes no decisions on most of them, so it does not
 * re-declare every enum of the contracts.
 */
public sealed interface OpsEvent {

    /** A normalised disruption alert ({@code disruptions.raw}). Re-issued alerts share the key. */
    record DisruptionObserved(String eventId, String key, String scopeType, String type, String alertLevel,
                              Instant windowStart, Instant windowEnd, String description, List<Place> places,
                              String source, Instant occurredAt) implements OpsEvent {
    }

    /** A booking the impact engine found affected ({@code bookings.impacted}). */
    record ImpactObserved(String impactId, String bookingId, String customer, String language, String disruptionId,
                          String impactKey, String disruptionType, String severityBand, int severityScore,
                          int affectedItems, Instant assessedAt) implements OpsEvent {
    }

    /** A saga step transition ({@code rebooking.saga.progress}), with a per-saga sequence. */
    record SagaProgressed(String sagaId, String bookingId, String impactId, String step, String stepStatus,
                          String sagaStatus, int attempt, String detail, long sequence, Instant occurredAt)
            implements OpsEvent {
    }

    /** A saga's final result ({@code rebooking.outcomes}). */
    record OutcomeDecided(String outcomeId, String sagaId, String bookingId, String impactId, String outcome,
                          String failedStep, String failureReason, String customer, Instant decidedAt) implements OpsEvent {
    }

    /** The customer message and agent summary for an outcome ({@code comms.generated}). */
    record MessageGenerated(String messageId, String sagaId, String bookingId, String outcomeStatus, String mode,
                            String fallbackReason, String language, String subject, String headline,
                            List<String> riskFlags, Instant generatedAt) implements OpsEvent {
    }
}
