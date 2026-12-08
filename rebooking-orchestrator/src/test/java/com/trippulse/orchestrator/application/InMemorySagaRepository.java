package com.trippulse.orchestrator.application;

import com.trippulse.orchestrator.application.port.out.ConcurrentSagaUpdateException;
import com.trippulse.orchestrator.application.port.out.SagaRepository;
import com.trippulse.orchestrator.domain.ChangeAction;
import com.trippulse.orchestrator.domain.CurrentItem;
import com.trippulse.orchestrator.domain.ItemSnapshot;
import com.trippulse.orchestrator.domain.OutcomeStatus;
import com.trippulse.orchestrator.domain.PlannedChange;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaEvent;
import com.trippulse.orchestrator.domain.SagaStatus;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Behaves like the JDBC repository: stores copies (so optimistic locking is real), keeps arrival
 * order, collects outbox events and records current items for rebooked sagas.
 */
public class InMemorySagaRepository implements SagaRepository {

    private record Stored(long seq, Saga saga) {
    }

    private final Map<UUID, Stored> sagas = new LinkedHashMap<>();
    private final Map<String, Map<String, CurrentItem>> items = new LinkedHashMap<>();
    private final List<SagaEvent> outbox = new ArrayList<>();
    private long seq;
    /** Fail the next N saves, simulating a crash after the supplier call but before the commit. */
    public final AtomicInteger failNextSaves = new AtomicInteger();
    /** Fail the first save of a saga matching this, once. */
    public volatile java.util.function.Predicate<Saga> crashOnceWhen = s -> false;

    @Override
    public synchronized boolean create(Saga saga) {
        // Same rule as the database: one saga per (impact, round), and saga ids are unique.
        if (sagas.containsKey(saga.id()) || sagas.values().stream().anyMatch(
                s -> s.saga().impactId().equals(saga.impactId()) && s.saga().round() == saga.round())) {
            return false;
        }
        outbox.addAll(saga.pendingEvents());
        saga.markPersisted(1);
        sagas.put(saga.id(), new Stored(++seq, copy(saga)));
        return true;
    }

    @Override
    public synchronized void save(Saga saga) {
        if (failNextSaves.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            throw new IllegalStateException("simulated crash before commit");
        }
        if (crashOnceWhen.test(saga)) {
            crashOnceWhen = s -> false;
            throw new IllegalStateException("simulated crash before commit");
        }
        Stored stored = sagas.get(saga.id());
        if (stored == null || stored.saga().version() != saga.version()) {
            throw new ConcurrentSagaUpdateException(saga.id(), saga.version());
        }
        outbox.addAll(saga.pendingEvents());
        if (saga.outcome().filter(o -> o == OutcomeStatus.REBOOKED).isPresent()) {
            for (PlannedChange c : saga.plan()) {
                if (!c.action().changesTheTrip()) {
                    continue;
                }
                ItemSnapshot now = c.action() == ChangeAction.CANCELLED ? c.original()
                        : new ItemSnapshot(c.itemId(), c.itemType(), c.chosen().supplierId(), c.chosen().name(),
                        c.original().locationCode(), c.chosen().window(), c.confirmationReference());
                items.computeIfAbsent(saga.bookingId(), k -> new LinkedHashMap<>())
                        .put(c.itemId(), new CurrentItem(now, c.action() == ChangeAction.CANCELLED, saga.id().toString()));
            }
        }
        saga.markPersisted(saga.version() + 1);
        sagas.put(saga.id(), new Stored(stored.seq(), copy(saga)));
    }

    @Override
    public synchronized Optional<Saga> find(UUID sagaId) {
        return Optional.ofNullable(sagas.get(sagaId)).map(s -> copy(s.saga()));
    }

    @Override
    public synchronized Optional<Saga> headOf(String bookingId) {
        return sagas.values().stream()
                .filter(s -> s.saga().bookingId().equals(bookingId) && !s.saga().status().isTerminal())
                .min(Comparator.comparingLong(Stored::seq))
                .map(s -> copy(s.saga()));
    }

    @Override
    public synchronized List<String> bookingsDue(Instant now, int limit) {
        return sagas.values().stream().map(s -> s.saga().bookingId()).distinct()
                .filter(b -> headOf(b).filter(h -> h.isDue(now)).isPresent())
                .limit(limit).toList();
    }

    @Override
    public synchronized List<Saga> list(SagaStatus status, String bookingId, int limit) {
        return sagas.values().stream().map(Stored::saga)
                .filter(s -> status == null || s.status() == status)
                .filter(s -> bookingId == null || s.bookingId().equals(bookingId))
                .limit(limit).map(InMemorySagaRepository::copy).toList();
    }

    @Override
    public synchronized Map<String, CurrentItem> currentItems(String bookingId) {
        return Map.copyOf(items.getOrDefault(bookingId, Map.of()));
    }

    public synchronized List<SagaEvent> outbox() {
        return List.copyOf(outbox);
    }

    public synchronized Saga stored(UUID id) {
        return copy(sagas.get(id).saga());
    }

    static Saga copy(Saga s) {
        return Saga.restore(s.id(), s.request(), s.createdAt(), s.status(), s.step(), s.attempt(), s.plan(),
                s.failedStep().orElse(null), s.failureReason().orElse(null), s.outcome().orElse(null),
                s.decision().orElse(null), s.progressSequence(), s.nextAttemptAt().orElse(null), s.updatedAt(),
                s.completedAt().orElse(null), s.version(), s.retry().orElse(null));
    }
}
