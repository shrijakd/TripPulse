package com.trippulse.orchestrator.application;

import com.trippulse.orchestrator.application.port.in.SagaAdministration;
import com.trippulse.orchestrator.application.port.out.SagaMetrics;
import com.trippulse.orchestrator.application.port.out.SagaRepository;
import com.trippulse.orchestrator.domain.CurrentItem;
import com.trippulse.orchestrator.domain.IllegalSagaTransitionException;
import com.trippulse.orchestrator.domain.RetryPolicy;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaStatus;

import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Agent actions. An approval saves the decision (optimistic lock: two agents cannot both decide)
 * and dispatches the saga, which continues with its holds. A retry inserts a new saga for the same
 * impact; the unique (impact, round) key makes a double click start it once.
 */
public final class SagaAdministrationService implements SagaAdministration {

    private final SagaRepository repository;
    private final SagaDispatcher dispatcher;
    private final SagaMetrics metrics;
    private final Clock clock;

    public SagaAdministrationService(SagaRepository repository, SagaDispatcher dispatcher, SagaMetrics metrics,
                                     Clock clock) {
        this.repository = repository;
        this.dispatcher = dispatcher;
        this.metrics = metrics;
        this.clock = clock;
    }

    @Override
    public List<Saga> list(SagaStatus status, String bookingId, int limit) {
        return repository.list(status, bookingId, Math.max(1, Math.min(limit, 500)));
    }

    @Override
    public Optional<Saga> find(UUID sagaId) {
        return repository.find(sagaId);
    }

    @Override
    public Collection<CurrentItem> currentItems(String bookingId) {
        return repository.currentItems(bookingId).values();
    }

    @Override
    public Saga approve(UUID sagaId, String decidedBy, String note) {
        Saga saga = repository.find(sagaId).orElseThrow(() -> new UnknownSagaException(sagaId));
        saga.approve(decidedBy, note, clock.instant());
        repository.save(saga);
        dispatcher.dispatch(saga.bookingId());
        return saga;
    }

    @Override
    public Saga reject(UUID sagaId, String decidedBy, String reason) {
        Saga saga = repository.find(sagaId).orElseThrow(() -> new UnknownSagaException(sagaId));
        saga.reject(decidedBy, reason, clock.instant());
        repository.save(saga);
        // A rejected saga is finished: the booking's next saga, if any, may now run.
        dispatcher.dispatch(saga.bookingId());
        return saga;
    }

    @Override
    public Saga retry(UUID sagaId, Requester requester, String note) {
        Saga previous = repository.find(sagaId).orElseThrow(() -> new UnknownSagaException(sagaId));
        if (previous.retryPolicy() == RetryPolicy.NEEDS_REVIEW && !requester.reviewer()) {
            throw new RetryNotPermittedException(sagaId);
        }
        Saga next = Saga.retry(previous, requester.name(), note, clock.instant());
        if (!repository.create(next)) {
            throw new IllegalSagaTransitionException("saga " + sagaId + " was already retried (saga " + next.id() + ")");
        }
        metrics.retried(previous.status());
        dispatcher.dispatch(next.bookingId());
        return next;
    }
}
