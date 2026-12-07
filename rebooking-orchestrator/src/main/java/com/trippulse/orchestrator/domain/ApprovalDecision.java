package com.trippulse.orchestrator.domain;

import java.time.Instant;

/** An agent's decision on a saga that needed approval. */
public record ApprovalDecision(boolean approved, String decidedBy, String note, Instant decidedAt) {

    public ApprovalDecision {
        if (decidedBy == null || decidedBy.isBlank()) {
            throw new IllegalArgumentException("decidedBy must not be blank");
        }
        note = note == null ? "" : note;
    }
}
