package com.trippulse.orchestrator.application.port.in;

import com.trippulse.orchestrator.domain.CurrentItem;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaStatus;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What agents do with sagas: look at them, approve or reject the ones waiting for a decision, and
 * start again the ones that ended without rebooking.
 */
public interface SagaAdministration {

    List<Saga> list(SagaStatus status, String bookingId, int limit);

    Optional<Saga> find(UUID sagaId);

    Collection<CurrentItem> currentItems(String bookingId);

    /** @throws UnknownSagaException, com.trippulse.orchestrator.domain.IllegalSagaTransitionException */
    Saga approve(UUID sagaId, String decidedBy, String note);

    Saga reject(UUID sagaId, String decidedBy, String reason);

    /**
     * Starts a new saga for the same impact as a finished one. A saga that was rolled back or
     * rejected may be retried by any agent; one that ended in manual review only by a reviewer
     * (an admin), who confirms the supplier side has been checked.
     *
     * @return the new saga (already dispatched)
     * @throws UnknownSagaException, RetryNotPermittedException,
     *         com.trippulse.orchestrator.domain.IllegalSagaTransitionException (not finished, finished
     *         as intended, or already retried)
     */
    Saga retry(UUID sagaId, Requester requester, String note);

    /** Who is asking, and whether they may clear a saga that needs manual review. */
    record Requester(String name, boolean reviewer) {

        public Requester {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("requester name is required");
            }
        }
    }

    class RetryNotPermittedException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public RetryNotPermittedException(UUID sagaId) {
            super("saga " + sagaId + " ended in manual review: only an admin can retry it, after checking the suppliers");
        }
    }

    class UnknownSagaException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public UnknownSagaException(UUID sagaId) {
            super("no saga " + sagaId);
        }
    }
}
