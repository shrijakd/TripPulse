package com.trippulse.orchestrator.domain;

/** Lifecycle of a rebooking saga. Mirrors the Avro SagaStatus enum. */
public enum SagaStatus {
    STARTED,
    RUNNING,
    AWAITING_APPROVAL,
    COMPENSATING,
    COMPLETED,
    COMPENSATED,
    FAILED,
    REJECTED;

    public boolean isTerminal() {
        return this == COMPLETED || this == COMPENSATED || this == FAILED || this == REJECTED;
    }

    /** States the executor can make progress on without a human. */
    public boolean isRunnable() {
        return this == STARTED || this == RUNNING || this == COMPENSATING;
    }
}
