package com.trippulse.orchestrator.application;

import com.trippulse.orchestrator.application.port.in.AcceptImpactUseCase;
import com.trippulse.orchestrator.application.port.out.ImpactDeduplicator;
import com.trippulse.orchestrator.application.port.out.SagaMetrics;
import com.trippulse.orchestrator.application.port.out.SagaRepository;
import com.trippulse.orchestrator.domain.RebookingRequest;
import com.trippulse.orchestrator.domain.Saga;

import java.time.Clock;

/**
 * Exactly one saga per impact, in two layers:
 * <ol>
 *   <li>Redis: a quick "seen it" check that absorbs replays without touching the database.</li>
 *   <li>Postgres: a unique constraint on {@code impact_id}. The real guarantee. The saga row and its
 *       STARTED outbox event are inserted in one transaction.</li>
 * </ol>
 * Redis is written only after the commit: a failed insert must never be remembered as processed.
 */
public final class ImpactIntakeService implements AcceptImpactUseCase {

    private final SagaRepository repository;
    private final ImpactDeduplicator deduplicator;
    private final SagaDispatcher dispatcher;
    private final SagaMetrics metrics;
    private final Clock clock;

    public ImpactIntakeService(SagaRepository repository, ImpactDeduplicator deduplicator, SagaDispatcher dispatcher,
                               SagaMetrics metrics, Clock clock) {
        this.repository = repository;
        this.deduplicator = deduplicator;
        this.dispatcher = dispatcher;
        this.metrics = metrics;
        this.clock = clock;
    }

    @Override
    public Acceptance accept(RebookingRequest request) {
        if (deduplicator.alreadySeen(request.impactId())) {
            metrics.duplicate("redis");
            return Acceptance.DUPLICATE;
        }
        boolean created = repository.create(Saga.start(request, clock.instant()));
        deduplicator.remember(request.impactId());
        if (!created) {
            metrics.duplicate("database");
            return Acceptance.DUPLICATE;
        }
        metrics.started();
        dispatcher.dispatch(request.bookingId());
        return Acceptance.ACCEPTED;
    }
}
