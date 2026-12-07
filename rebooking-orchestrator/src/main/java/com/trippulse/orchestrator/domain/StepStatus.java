package com.trippulse.orchestrator.domain;

/** What happened to a step. Mirrors the Avro StepStatus enum. */
public enum StepStatus {
    STARTED,
    SUCCEEDED,
    FAILED,
    SKIPPED,
    COMPENSATING,
    COMPENSATED
}
