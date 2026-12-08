package com.trippulse.orchestrator.domain;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * One rebooking saga: the state machine, with no I/O. The executor calls suppliers and tells the
 * saga what happened; the saga decides what that means and records the events to publish.
 *
 * <pre>
 * STARTED -> RUNNING -> (FIND_ALTERNATIVES) -> AWAITING_APPROVAL -> RUNNING ... -> COMPLETED
 *                    \-> step fails for good -> COMPENSATING -> COMPENSATED
 *                                                            \-> FAILED (manual review)
 *            AWAITING_APPROVAL -> REJECTED
 * </pre>
 *
 * <p>A finished saga is never reopened. A retry is a new saga for the same impact (round 1, 2 ...)
 * that points back at the one it replaces, so each attempt keeps its own history and outcome, and
 * the new outcome reaches customers as a new message.
 *
 * <p>The {@code version} supports optimistic locking: the repository only saves a saga whose
 * version still matches the stored row, so two workers can never both advance the same saga.
 */
public final class Saga {

    private final UUID id;
    private final RebookingRequest request;
    private final Instant createdAt;
    private SagaStatus status;
    private SagaStep step;
    private int attempt;
    private List<PlannedChange> plan;
    private SagaStep failedStep;
    private String failureReason;
    private OutcomeStatus outcome;
    private ApprovalDecision decision;
    private long progressSequence;
    private Instant nextAttemptAt;
    private Instant updatedAt;
    private Instant completedAt;
    private long version;
    private final SagaRetry retry;
    private final List<SagaEvent> pending = new ArrayList<>();

    private Saga(UUID id, RebookingRequest request, Instant createdAt, SagaStatus status, SagaStep step, int attempt,
                 List<PlannedChange> plan, SagaStep failedStep, String failureReason, OutcomeStatus outcome,
                 ApprovalDecision decision, long progressSequence, Instant nextAttemptAt, Instant updatedAt,
                 Instant completedAt, long version, SagaRetry retry) {
        this.id = Objects.requireNonNull(id, "id");
        this.request = Objects.requireNonNull(request, "request");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
        this.status = Objects.requireNonNull(status, "status");
        this.step = Objects.requireNonNull(step, "step");
        this.attempt = attempt;
        this.plan = List.copyOf(plan);
        this.failedStep = failedStep;
        this.failureReason = failureReason;
        this.outcome = outcome;
        this.decision = decision;
        this.progressSequence = progressSequence;
        this.nextAttemptAt = nextAttemptAt;
        this.updatedAt = updatedAt;
        this.completedAt = completedAt;
        this.version = version;
        this.retry = retry;
    }

    /** A new saga for an impact, with its first progress event. */
    public static Saga start(RebookingRequest request, Instant now) {
        Saga saga = new Saga(idFor(request.impactId()), request, now, SagaStatus.STARTED, SagaStep.FIND_ALTERNATIVES, 0,
                List.of(), null, null, null, null, 0, now, now, null, 0, null);
        saga.progress(StepStatus.STARTED, 1, "impact " + request.impactId() + " received", now);
        return saga;
    }

    /**
     * A new saga for the same impact as {@code previous}, which must have ended in a way that allows
     * it (see {@link #retryPolicy()}; who may retry what is the caller's decision). It plans from
     * scratch against the trip as it is now.
     *
     * <p>Its id follows from the impact and the round, so asking twice to retry the same saga
     * produces the same id and the second insert is refused: one retry per round, never two.
     */
    public static Saga retry(Saga previous, String requestedBy, String note, Instant now) {
        if (previous.retryPolicy() == RetryPolicy.NOT_RETRYABLE) {
            throw new IllegalSagaTransitionException("cannot retry saga " + previous.id + " while " + previous.status
                    + previous.outcome().map(o -> " (" + o + ")").orElse(""));
        }
        int round = previous.round() + 1;
        SagaRetry lineage = new SagaRetry(round, previous.id, requestedBy, note, now);
        Saga saga = new Saga(idFor(previous.impactId(), round), previous.request, now, SagaStatus.STARTED,
                SagaStep.FIND_ALTERNATIVES, 0, List.of(), null, null, null, null, 0, now, now, null, 0, lineage);
        saga.progress(StepStatus.STARTED, 1, "retry " + round + " of saga " + previous.id + " (" + previous.status
                + ") requested by " + requestedBy + (lineage.note() == null ? "" : ": " + lineage.note()), now);
        return saga;
    }

    /** Rebuilds a stored saga. No events are produced. */
    public static Saga restore(UUID id, RebookingRequest request, Instant createdAt, SagaStatus status, SagaStep step,
                               int attempt, List<PlannedChange> plan, SagaStep failedStep, String failureReason,
                               OutcomeStatus outcome, ApprovalDecision decision, long progressSequence,
                               Instant nextAttemptAt, Instant updatedAt, Instant completedAt, long version,
                               SagaRetry retry) {
        return new Saga(id, request, createdAt, status, step, attempt, plan, failedStep, failureReason, outcome, decision,
                progressSequence, nextAttemptAt, updatedAt, completedAt, version, retry);
    }

    /** One saga per impact: the id is derived from the impact id, so a replayed impact maps to the same saga. */
    public static UUID idFor(String impactId) {
        return UUID.nameUUIDFromBytes(("saga:" + impactId).getBytes(StandardCharsets.UTF_8));
    }

    /** The saga of an impact for a given round; round 0 is the original and keeps its historical id. */
    public static UUID idFor(String impactId, int round) {
        return round == 0 ? idFor(impactId)
                : UUID.nameUUIDFromBytes(("saga:" + impactId + ":round:" + round).getBytes(StandardCharsets.UTF_8));
    }

    /** How this saga ended decides whether it may be run again. */
    public RetryPolicy retryPolicy() {
        return switch (status) {
            case COMPENSATED, REJECTED -> RetryPolicy.SAFE;
            case FAILED -> RetryPolicy.NEEDS_REVIEW;
            default -> RetryPolicy.NOT_RETRYABLE;
        };
    }

    // ---------------------------------------------------------------------------------------------
    // Forward path
    // ---------------------------------------------------------------------------------------------

    /** Can the executor work on this saga now? (Not waiting for a human, not backing off.) */
    public boolean isDue(Instant now) {
        return status.isRunnable() && (nextAttemptAt == null || !nextAttemptAt.isAfter(now));
    }

    /** Starts an attempt of the current step (forward or compensation). */
    public void beginAttempt(Instant now) {
        require(status.isRunnable(), "begin an attempt");
        if (status == SagaStatus.STARTED) {
            status = SagaStatus.RUNNING;
        }
        attempt++;
        nextAttemptAt = null;
        boolean announcedAtCreation = step == SagaStep.FIND_ALTERNATIVES && attempt == 1;
        if (status == SagaStatus.RUNNING && !announcedAtCreation) {
            progress(StepStatus.STARTED, attempt, null, now);
        }
        updatedAt = now;
    }

    /**
     * FIND_ALTERNATIVES finished with this plan. Ends the saga when there is nothing to change, parks
     * it for approval when the plan drops items or changes many, otherwise moves on to the holds.
     */
    public void planned(List<PlannedChange> newPlan, int maxAutoChanges, Instant now) {
        require(status == SagaStatus.RUNNING && step == SagaStep.FIND_ALTERNATIVES, "record a plan");
        plan = List.copyOf(newPlan);
        long changes = plan.stream().filter(c -> c.action().changesTheTrip()).count();
        long cancellations = plan.stream().filter(c -> c.action() == ChangeAction.CANCELLED).count();
        if (changes == 0) {
            progress(StepStatus.SUCCEEDED, attempt, "nothing to rebook", now);
            finish(SagaStatus.COMPLETED, OutcomeStatus.NO_ACTION_NEEDED, now);
            return;
        }
        if (cancellations > 0 || changes > maxAutoChanges) {
            status = SagaStatus.AWAITING_APPROVAL;
            String why = cancellations > 0
                    ? cancellations + " item(s) have no alternative and would be cancelled"
                    : changes + " changes exceed the automatic limit of " + maxAutoChanges;
            progress(StepStatus.SUCCEEDED, attempt, "approval required: " + why, now);
            moveTo(SagaStep.HOLD_HOTEL, now);
            nextAttemptAt = null;
            return;
        }
        progress(StepStatus.SUCCEEDED, attempt, changes + " change(s) planned", now);
        moveTo(SagaStep.HOLD_HOTEL, now);
    }

    /** Records progress inside a step (a hold placed, a confirmation received) without finishing it. */
    public void update(PlannedChange change, Instant now) {
        List<PlannedChange> next = new ArrayList<>(plan.size());
        boolean found = false;
        for (PlannedChange c : plan) {
            if (c.itemId().equals(change.itemId())) {
                next.add(change);
                found = true;
            } else {
                next.add(c);
            }
        }
        if (!found) {
            throw new IllegalArgumentException("item " + change.itemId() + " is not in the plan");
        }
        plan = List.copyOf(next);
        updatedAt = now;
    }

    public void stepSucceeded(String detail, Instant now) {
        require(status == SagaStatus.RUNNING, "complete a step");
        progress(StepStatus.SUCCEEDED, attempt, detail, now);
        advance(now);
    }

    /** The step has nothing to do for this booking (no tour to hold ...). */
    public void stepSkipped(String detail, Instant now) {
        require(status == SagaStatus.RUNNING, "skip a step");
        progress(StepStatus.SKIPPED, attempt, detail, now);
        advance(now);
    }

    /**
     * The current forward step failed. A retryable failure with attempts left waits until
     * {@code retryAt}; anything else starts compensation.
     */
    public void stepFailed(String detail, boolean retryable, Instant retryAt, int maxAttempts, Instant now) {
        require(status == SagaStatus.RUNNING, "fail a step");
        progress(StepStatus.FAILED, attempt, detail, now);
        if (retryable && attempt < maxAttempts) {
            nextAttemptAt = retryAt;
            updatedAt = now;
            return;
        }
        startCompensation(detail, now);
    }

    /** Something broke that compensation cannot repair (an original reservation is already cancelled). */
    public void requireManualReview(String reason, Instant now) {
        require(!status.isTerminal() && status != SagaStatus.AWAITING_APPROVAL, "escalate to manual review");
        if (failedStep == null) {
            failedStep = step;
        }
        failureReason = failureReason == null ? reason : failureReason + "; " + reason;
        status = SagaStatus.FAILED;
        progress(StepStatus.FAILED, attempt, reason, now);
        finish(SagaStatus.FAILED, OutcomeStatus.MANUAL_REVIEW, now);
    }

    // ---------------------------------------------------------------------------------------------
    // Compensation
    // ---------------------------------------------------------------------------------------------

    private void startCompensation(String reason, Instant now) {
        failedStep = step;
        failureReason = reason;
        status = SagaStatus.COMPENSATING;
        attempt = 0;
        nextAttemptAt = now;
        progress(StepStatus.COMPENSATING, 0, reason, now);
    }

    /** Releasing holds failed. Retry while attempts remain, then hand over to a person. */
    public void compensationFailed(String detail, boolean retryable, Instant retryAt, int maxAttempts, Instant now) {
        require(status == SagaStatus.COMPENSATING, "fail compensation");
        if (retryable && attempt < maxAttempts) {
            progress(StepStatus.FAILED, attempt, "compensation: " + detail, now);
            nextAttemptAt = retryAt;
            updatedAt = now;
            return;
        }
        requireManualReview("compensation failed: " + detail, now);
    }

    /** Every hold is released: the trip is exactly as it was. */
    public void compensated(Instant now) {
        require(status == SagaStatus.COMPENSATING, "finish compensation");
        status = SagaStatus.COMPENSATED;
        progress(StepStatus.COMPENSATED, attempt, "all holds released", now);
        finish(SagaStatus.COMPENSATED, OutcomeStatus.ROLLED_BACK, now);
    }

    // ---------------------------------------------------------------------------------------------
    // Approval
    // ---------------------------------------------------------------------------------------------

    public void approve(String decidedBy, String note, Instant now) {
        require(status == SagaStatus.AWAITING_APPROVAL, "approve");
        decision = new ApprovalDecision(true, decidedBy, note, now);
        status = SagaStatus.RUNNING;
        attempt = 0;
        nextAttemptAt = now;
        updatedAt = now;
    }

    public void reject(String decidedBy, String reason, Instant now) {
        require(status == SagaStatus.AWAITING_APPROVAL, "reject");
        decision = new ApprovalDecision(false, decidedBy, reason, now);
        status = SagaStatus.REJECTED;
        progress(StepStatus.SKIPPED, 0, "rejected by " + decidedBy + (reason == null || reason.isBlank() ? "" : ": " + reason), now);
        finish(SagaStatus.REJECTED, OutcomeStatus.REJECTED, now);
    }

    // ---------------------------------------------------------------------------------------------
    // Internals
    // ---------------------------------------------------------------------------------------------

    private void advance(Instant now) {
        Optional<SagaStep> next = step.next();
        if (next.isEmpty()) {
            finish(SagaStatus.COMPLETED, OutcomeStatus.REBOOKED, now);
        } else {
            moveTo(next.get(), now);
        }
    }

    private void moveTo(SagaStep next, Instant now) {
        step = next;
        attempt = 0;
        nextAttemptAt = now;
        updatedAt = now;
    }

    private void finish(SagaStatus terminal, OutcomeStatus result, Instant now) {
        status = terminal;
        outcome = result;
        completedAt = now;
        nextAttemptAt = null;
        updatedAt = now;
        pending.add(new SagaEvent.Finished(eventId("outcome"), result, failedStep, failureReason, now));
    }

    private void progress(StepStatus stepStatus, int forAttempt, String detail, Instant now) {
        progressSequence++;
        SagaStep reported = stepStatus == StepStatus.COMPENSATING || stepStatus == StepStatus.COMPENSATED
                ? failedStep : step;
        pending.add(new SagaEvent.Progress(eventId("progress:" + progressSequence), reported, stepStatus, status,
                Math.max(1, forAttempt), detail, progressSequence, now));
    }

    private UUID eventId(String suffix) {
        return UUID.nameUUIDFromBytes((id + ":" + suffix).getBytes(StandardCharsets.UTF_8));
    }

    private void require(boolean condition, String action) {
        if (!condition) {
            throw new IllegalSagaTransitionException("cannot " + action + " in saga " + id + " while " + status
                    + " at " + step);
        }
    }

    /** Events produced since the saga was loaded, handed to the repository and then cleared. */
    public List<SagaEvent> drainEvents() {
        List<SagaEvent> events = List.copyOf(pending);
        pending.clear();
        return events;
    }

    public List<SagaEvent> pendingEvents() {
        return Collections.unmodifiableList(pending);
    }

    public UUID id() {
        return id;
    }

    public RebookingRequest request() {
        return request;
    }

    public String bookingId() {
        return request.bookingId();
    }

    public String impactId() {
        return request.impactId();
    }

    public Instant createdAt() {
        return createdAt;
    }

    public SagaStatus status() {
        return status;
    }

    public SagaStep step() {
        return step;
    }

    public int attempt() {
        return attempt;
    }

    public List<PlannedChange> plan() {
        return plan;
    }

    public Optional<SagaStep> failedStep() {
        return Optional.ofNullable(failedStep);
    }

    public Optional<String> failureReason() {
        return Optional.ofNullable(failureReason);
    }

    public Optional<OutcomeStatus> outcome() {
        return Optional.ofNullable(outcome);
    }

    public Optional<ApprovalDecision> decision() {
        return Optional.ofNullable(decision);
    }

    public long progressSequence() {
        return progressSequence;
    }

    public Optional<Instant> nextAttemptAt() {
        return Optional.ofNullable(nextAttemptAt);
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public Optional<Instant> completedAt() {
        return Optional.ofNullable(completedAt);
    }

    public long version() {
        return version;
    }

    /** Set when a person started this saga again after an earlier one for the same impact. */
    public Optional<SagaRetry> retry() {
        return Optional.ofNullable(retry);
    }

    /** 0 for the original saga of an impact, then 1, 2 ... for each retry. */
    public int round() {
        return retry == null ? 0 : retry.round();
    }

    /** Called by the repository after a successful save: the row now has this version. */
    public void markPersisted(long newVersion) {
        if (newVersion <= version) {
            throw new IllegalArgumentException("version must increase");
        }
        version = newVersion;
        pending.clear();
    }
}
