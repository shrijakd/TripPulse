package com.trippulse.dashboard.domain;

import java.time.Instant;
import java.util.List;

/** Immutable views of the live state: what snapshots and deltas carry to the browser. */
public final class Views {

    private Views() {
    }

    /**
     * One disruption, folded by impact key: a storm warning re-issued five times is one row with
     * {@code alertCount} 5 and the latest level and window.
     */
    public record DisruptionView(String key, String scopeType, String type, String alertLevel, Instant windowStart,
                                 Instant windowEnd, String description, List<Place> places, String source,
                                 int alertCount, Instant firstAlertAt, Instant lastAlertAt, int affectedBookings) {
    }

    /** One affected booking with the state of its latest saga. */
    public record BookingView(String bookingId, String customer, String language, String impactKey,
                              String disruptionType, String severityBand, int severityScore, int affectedItems,
                              Instant impactedAt, String latestSagaId, String sagaStatus, String step, String outcome,
                              int sagaCount, MessageView latestMessage, Instant updatedAt) {
    }

    /**
     * One saga: where it is now, the last steps it took, and whether a person can act on it.
     *
     * @param retryPolicy  SAFE, NEEDS_REVIEW or NOT_RETRYABLE, as the orchestrator judges it (the
     *                     orchestrator checks again; this only decides which buttons to show)
     * @param supersededBy a later saga for the same impact (a retry), if any: this one can no longer
     *                     be retried
     */
    public record SagaView(String sagaId, String bookingId, String impactId, String status, String step,
                           String stepStatus, int attempt, String detail, long sequence, Instant startedAt,
                           Instant updatedAt, String outcome, String failedStep, String failureReason,
                           String retryPolicy, String supersededBy, List<ProgressEntry> timeline, String messageId) {
    }

    public record ProgressEntry(long sequence, String step, String stepStatus, int attempt, String detail, Instant at) {
    }

    /** The customer message generated for a saga outcome, in short. */
    public record MessageView(String messageId, String sagaId, String outcomeStatus, String mode, String fallbackReason,
                              String language, String subject, String headline, List<String> riskFlags,
                              Instant generatedAt) {
    }
}
