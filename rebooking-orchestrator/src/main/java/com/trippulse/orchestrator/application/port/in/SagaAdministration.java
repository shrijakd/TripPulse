package com.trippulse.orchestrator.application.port.in;

import com.trippulse.orchestrator.domain.CurrentItem;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaStatus;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** What agents do with sagas: look at them, approve or reject the ones waiting for a decision. */
public interface SagaAdministration {

    List<Saga> list(SagaStatus status, String bookingId, int limit);

    Optional<Saga> find(UUID sagaId);

    Collection<CurrentItem> currentItems(String bookingId);

    /** @throws UnknownSagaException, com.trippulse.orchestrator.domain.IllegalSagaTransitionException */
    Saga approve(UUID sagaId, String decidedBy, String note);

    Saga reject(UUID sagaId, String decidedBy, String reason);

    class UnknownSagaException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public UnknownSagaException(UUID sagaId) {
            super("no saga " + sagaId);
        }
    }
}
