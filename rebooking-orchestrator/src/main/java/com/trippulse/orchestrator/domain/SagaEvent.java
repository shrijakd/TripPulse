package com.trippulse.orchestrator.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * Facts a saga transition produces. They are written to the outbox in the same transaction as the
 * saga's new state, so state and events can never disagree.
 *
 * <p>Event ids are derived from the saga id and sequence, not random: if a crash makes the relay
 * publish an event twice, both copies carry the same id and consumers drop the second.
 */
public sealed interface SagaEvent {

    UUID eventId();

    Instant at();

    /** One step transition. Goes to rebooking.saga.progress. */
    record Progress(UUID eventId, SagaStep step, StepStatus stepStatus, SagaStatus sagaStatus, int attempt,
                    String detail, long sequence, Instant at) implements SagaEvent {
    }

    /** The saga is over. Goes to rebooking.outcomes. */
    record Finished(UUID eventId, OutcomeStatus outcome, SagaStep failedStep, String failureReason, Instant at)
            implements SagaEvent {
    }
}
