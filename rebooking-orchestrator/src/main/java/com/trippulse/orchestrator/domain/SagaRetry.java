package com.trippulse.orchestrator.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Lineage of a saga that a person started again after an earlier saga for the same impact ended.
 *
 * @param round       1 for the first retry, 2 for the next ... (the original saga is round 0)
 * @param retryOf     the saga this one replaces
 * @param requestedBy who asked for it (token subject)
 */
public record SagaRetry(int round, UUID retryOf, String requestedBy, String note, Instant requestedAt) {

    public SagaRetry {
        if (round < 1) {
            throw new IllegalArgumentException("a retry has round 1 or more");
        }
        Objects.requireNonNull(retryOf, "retryOf");
        Objects.requireNonNull(requestedAt, "requestedAt");
        if (requestedBy == null || requestedBy.isBlank()) {
            throw new IllegalArgumentException("requestedBy is required");
        }
        note = note == null || note.isBlank() ? null : note.strip();
    }
}
