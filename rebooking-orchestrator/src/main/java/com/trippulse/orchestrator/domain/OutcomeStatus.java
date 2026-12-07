package com.trippulse.orchestrator.domain;

/** The result the customer experiences. Mirrors the Avro RebookingOutcomeStatus enum. */
public enum OutcomeStatus {
    /** Every affected item was moved or replaced and the originals cancelled. */
    REBOOKED,
    /** A step failed and every hold was released: the trip is exactly as before. */
    ROLLED_BACK,
    /** The saga could not finish or undo cleanly. A person must look at it. */
    MANUAL_REVIEW,
    /** An agent rejected the proposed changes. */
    REJECTED,
    /** Nothing to change: only flights were hit (the airline re-accommodates), or items already moved. */
    NO_ACTION_NEEDED
}
