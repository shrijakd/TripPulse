package com.trippulse.orchestrator.application;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.orchestrator.application.port.out.SagaMetrics;
import com.trippulse.orchestrator.application.port.out.SagaRepository;
import com.trippulse.orchestrator.application.port.out.SupplierGateway;
import com.trippulse.orchestrator.application.port.out.SupplierRejectedException;
import com.trippulse.orchestrator.application.port.out.SupplierUnavailableException;
import com.trippulse.orchestrator.domain.Candidate;
import com.trippulse.orchestrator.domain.ChangePlanner;
import com.trippulse.orchestrator.domain.CurrentItem;
import com.trippulse.orchestrator.domain.ImpactedItem;
import com.trippulse.orchestrator.domain.PlannedChange;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaStatus;
import com.trippulse.orchestrator.domain.SagaStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Drives one saga as far as it can go right now: runs each due step against the suppliers, tells
 * the saga what happened, and saves after <b>every</b> step (state and outbox events together).
 *
 * <p>Crash safety comes from that save cadence plus idempotent supplier calls: after a crash the
 * saga resumes at the last saved step and repeats at most that one step. Repeating a hold reuses its
 * idempotency key; repeating a confirm, release or cancellation is a no-op at the supplier.
 *
 * <p>Retries never sleep. A failed attempt stores {@code nextAttemptAt} and returns; the recovery
 * scan picks the saga up when it is due, on any instance.
 */
public final class SagaExecutor {

    private static final Logger log = LoggerFactory.getLogger(SagaExecutor.class);
    private static final int MAX_TRANSITIONS_PER_RUN = 50;

    private final SagaRepository repository;
    private final SupplierGateway suppliers;
    private final ChangePlanner planner;
    private final OrchestratorSettings settings;
    private final SagaMetrics metrics;
    private final Clock clock;

    public SagaExecutor(SagaRepository repository, SupplierGateway suppliers, ChangePlanner planner,
                        OrchestratorSettings settings, SagaMetrics metrics, Clock clock) {
        this.repository = repository;
        this.suppliers = suppliers;
        this.planner = planner;
        this.settings = settings;
        this.metrics = metrics;
        this.clock = clock;
    }

    /** Runs due steps until the saga ends, waits for approval, or backs off. Returns the saga. */
    public Saga advance(Saga saga) {
        for (int i = 0; i < MAX_TRANSITIONS_PER_RUN && saga.isDue(clock.instant()); i++) {
            if (saga.status() == SagaStatus.COMPENSATING) {
                compensate(saga);
            } else {
                runStep(saga);
            }
            repository.save(saga);
            if (saga.status().isTerminal()) {
                Instant decided = saga.completedAt().orElse(clock.instant());
                if (saga.round() == 0) {
                    metrics.finished(saga.outcome().orElseThrow(),
                            Duration.between(saga.request().triggeredAt(), decided));
                } else {
                    metrics.retryFinished(saga.outcome().orElseThrow());
                }
                log.info("Saga {} for booking {} finished: {} ({})", saga.id(), saga.bookingId(),
                        saga.outcome().orElseThrow(), saga.failureReason().orElse("ok"));
            }
        }
        return saga;
    }

    // ---------------------------------------------------------------------------------------------

    private void runStep(Saga saga) {
        Instant now = clock.instant();
        SagaStep step = saga.step();
        long started = System.nanoTime();
        saga.beginAttempt(now);
        try {
            switch (step) {
                case FIND_ALTERNATIVES -> findAlternatives(saga);
                case CONFIRM_ALL -> confirmAll(saga);
                default -> holdAll(saga, step.holds().orElseThrow());
            }
            metrics.step(step, "ok", elapsed(started));
        } catch (SupplierUnavailableException e) {
            boolean lastAttempt = saga.attempt() >= settings.maxStepAttempts();
            metrics.step(step, lastAttempt ? "failed" : "retry", elapsed(started));
            if (lastAttempt && anyOriginalCancelled(saga)) {
                saga.requireManualReview(step + " could not finish after original reservations were cancelled: "
                        + e.getMessage(), clock.instant());
            } else {
                Instant retryAt = clock.instant().plus(settings.backoff(saga.attempt(), e.retryAfter()));
                saga.stepFailed(e.getMessage(), true, retryAt, settings.maxStepAttempts(), clock.instant());
            }
        } catch (SupplierRejectedException e) {
            metrics.step(step, "failed", elapsed(started));
            if (anyOriginalCancelled(saga)) {
                saga.requireManualReview(step + " rejected after original reservations were cancelled: "
                        + e.getMessage(), clock.instant());
            } else {
                saga.stepFailed(e.getMessage(), false, null, settings.maxStepAttempts(), clock.instant());
            }
        }
    }

    private void findAlternatives(Saga saga) {
        Map<String, CurrentItem> current = repository.currentItems(saga.bookingId());
        Map<String, ImpactedItem> unique = new LinkedHashMap<>();
        saga.request().items().forEach(item -> unique.putIfAbsent(item.item().itemId(), item));

        List<PlannedChange> plan = new ArrayList<>(unique.size());
        for (ImpactedItem item : unique.values()) {
            switch (planner.decide(item, current.get(item.item().itemId()))) {
                case ChangePlanner.Keep keep -> plan.add(keep.change());
                case ChangePlanner.Search search ->
                        plan.add(planner.plan(search, suppliers.findAlternatives(search, settings.alternativesLimit())));
            }
        }
        saga.planned(plan, settings.maxAutoChanges(), clock.instant());
    }

    private void holdAll(Saga saga, ItemType type) {
        List<PlannedChange> todo = saga.plan().stream()
                .filter(c -> c.itemType() == type && c.action().needsHold())
                .toList();
        if (todo.isEmpty()) {
            saga.stepSkipped("no " + label(type) + " to change", clock.instant());
            return;
        }
        List<String> held = new ArrayList<>();
        for (PlannedChange change : todo) {
            PlannedChange done = change.holdState().isOutstanding() ? change : holdFirstAvailable(saga, change);
            saga.update(done, clock.instant());
            held.add(done.chosen().name() + " " + done.chosen().window().start());
        }
        saga.stepSucceeded(held.size() + " " + label(type) + " hold(s): " + String.join(", ", held), clock.instant());
    }

    /** Tries the candidates best first; a sold-out one falls through to the next. */
    private PlannedChange holdFirstAvailable(Saga saga, PlannedChange change) {
        for (Candidate candidate : change.candidates()) {
            String key = saga.id() + ":" + change.itemId() + ":" + candidate.offerId();
            try {
                String holdId = suppliers.placeHold(change.itemType(), candidate.offerId(), saga.bookingId(), key);
                return change.held(candidate, holdId);
            } catch (SupplierRejectedException e) {
                if (e.reason() != SupplierRejectedException.Reason.OFFER_UNAVAILABLE) {
                    throw e;
                }
                log.debug("Offer {} for {} is gone, trying the next candidate", candidate.offerId(), change.itemId());
            }
        }
        throw new SupplierRejectedException(SupplierRejectedException.Reason.OFFER_UNAVAILABLE,
                "every alternative for " + change.original().name() + " (" + change.itemId() + ") is gone");
    }

    /**
     * Confirms every hold, then cancels the reservations they replace. The cancellations are the
     * point of no return, which is why they come last: until then, compensation can undo everything.
     */
    private void confirmAll(Saga saga) {
        int confirmed = 0;
        for (PlannedChange change : saga.plan()) {
            if (change.holdState() == com.trippulse.orchestrator.domain.HoldState.HELD) {
                String reference = suppliers.confirm(change.itemType(), change.holdId());
                saga.update(change.confirmed(reference), clock.instant());
                confirmed++;
            }
        }
        int cancelled = 0;
        for (PlannedChange change : saga.plan()) {
            if (change.mustCancelOriginal()) {
                suppliers.cancelReservation(change.itemType(), change.original().supplierReference());
                saga.update(change.originalWasCancelled(), clock.instant());
                cancelled++;
            }
        }
        saga.stepSucceeded(confirmed + " confirmed, " + cancelled + " original reservation(s) cancelled", clock.instant());
    }

    /** Releases outstanding holds, newest first. An unknown or expired hold counts as released. */
    private void compensate(Saga saga) {
        saga.beginAttempt(clock.instant());
        try {
            List<PlannedChange> outstanding = new ArrayList<>(saga.plan().stream()
                    .filter(c -> c.holdState().isOutstanding())
                    .toList());
            java.util.Collections.reverse(outstanding);
            for (PlannedChange change : outstanding) {
                try {
                    suppliers.release(change.itemType(), change.holdId());
                } catch (SupplierRejectedException e) {
                    log.info("Hold {} already gone during compensation: {}", change.holdId(), e.getMessage());
                }
                saga.update(change.released(), clock.instant());
            }
            if (anyOriginalCancelled(saga)) {
                saga.requireManualReview("original reservation(s) were already cancelled and cannot be restored",
                        clock.instant());
            } else {
                saga.compensated(clock.instant());
            }
        } catch (SupplierUnavailableException e) {
            Instant retryAt = clock.instant().plus(settings.backoff(saga.attempt(), e.retryAfter()));
            saga.compensationFailed(e.getMessage(), true, retryAt, settings.maxCompensationAttempts(), clock.instant());
        }
    }

    private static boolean anyOriginalCancelled(Saga saga) {
        return saga.plan().stream().anyMatch(PlannedChange::originalCancelled);
    }

    private static String label(ItemType type) {
        return type.name().toLowerCase(Locale.ROOT);
    }

    private static Duration elapsed(long startedNanos) {
        return Duration.ofNanos(System.nanoTime() - startedNanos);
    }
}
