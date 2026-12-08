package com.trippulse.orchestrator.application;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.orchestrator.MutableClock;
import com.trippulse.orchestrator.application.port.out.SagaMetrics;
import com.trippulse.orchestrator.domain.ChangeAction;
import com.trippulse.orchestrator.domain.ChangePlanner;
import com.trippulse.orchestrator.domain.HoldState;
import com.trippulse.orchestrator.domain.OutcomeStatus;
import com.trippulse.orchestrator.domain.PlannedChange;
import com.trippulse.orchestrator.domain.RebookingRequest;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaEvent;
import com.trippulse.orchestrator.domain.SagaStatus;
import com.trippulse.orchestrator.domain.SagaStep;
import com.trippulse.orchestrator.domain.StepStatus;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.trippulse.orchestrator.Fixtures.AVAILABLE;
import static com.trippulse.orchestrator.Fixtures.COACH;
import static com.trippulse.orchestrator.Fixtures.HOTEL;
import static com.trippulse.orchestrator.Fixtures.T0;
import static com.trippulse.orchestrator.Fixtures.TOUR;
import static com.trippulse.orchestrator.Fixtures.flightDelayed;
import static com.trippulse.orchestrator.Fixtures.knockOn;
import static com.trippulse.orchestrator.Fixtures.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SagaExecutorTest {

    final MutableClock clock = new MutableClock(T0);
    final InMemorySagaRepository repository = new InMemorySagaRepository();
    final FakeSupplierGateway suppliers = new FakeSupplierGateway();
    final List<String> finished = new ArrayList<>();
    final SagaMetrics metrics = new SagaMetrics() {
        @Override
        public void started() {
        }

        @Override
        public void duplicate(String detectedBy) {
        }

        @Override
        public void step(SagaStep step, String result, Duration duration) {
        }

        @Override
        public void finished(OutcomeStatus outcome, Duration latency) {
            finished.add(outcome + " " + latency);
        }

        @Override
        public void retried(com.trippulse.orchestrator.domain.SagaStatus from) {
        }

        @Override
        public void retryFinished(com.trippulse.orchestrator.domain.OutcomeStatus outcome) {
        }

        @Override
        public void lockContended() {
        }
    };

    SagaExecutor executor(int maxAutoChanges) {
        return new SagaExecutor(repository, suppliers, new ChangePlanner(Duration.ofHours(24), 3),
                new OrchestratorSettings(3, 2, Duration.ofMillis(100), Duration.ofSeconds(1), maxAutoChanges, 10),
                metrics, clock);
    }

    final SagaExecutor executor = executor(3);

    /** Creates the saga and keeps advancing it (moving the clock past any backoff) until it parks. */
    Saga run(RebookingRequest request) {
        Saga created = Saga.start(request, clock.instant());
        repository.create(created);
        return resume(created.id());
    }

    Saga resume(java.util.UUID id) {
        Saga saga = repository.find(id).orElseThrow();
        for (int i = 0; i < 20 && !saga.status().isTerminal() && saga.status() != SagaStatus.AWAITING_APPROVAL; i++) {
            saga = executor.advance(saga);
            clock.advance(Duration.ofSeconds(2));
        }
        return repository.stored(id);
    }

    static PlannedChange change(Saga saga, String itemId) {
        return saga.plan().stream().filter(c -> c.itemId().equals(itemId)).findFirst().orElseThrow();
    }

    List<SagaEvent.Progress> progress() {
        return repository.outbox().stream().filter(e -> e instanceof SagaEvent.Progress).map(e -> (SagaEvent.Progress) e).toList();
    }

    @Test
    void rebooksKnockOnItemsAndCancelsTheOriginalsLast() {
        Saga saga = run(request("imp-1", flightDelayed(), knockOn(COACH), knockOn(TOUR)));

        assertThat(saga.status()).isEqualTo(SagaStatus.COMPLETED);
        assertThat(saga.outcome()).contains(OutcomeStatus.REBOOKED);
        assertThat(change(saga, "F1").action()).isEqualTo(ChangeAction.UNCHANGED);
        PlannedChange tour = change(saga, "T1");
        assertThat(tour.action()).isEqualTo(ChangeAction.RESCHEDULED);
        assertThat(tour.chosen().window().start()).isEqualTo(AVAILABLE);
        assertThat(tour.holdState()).isEqualTo(HoldState.CONFIRMED);
        assertThat(tour.confirmationReference()).startsWith("CNF-");
        assertThat(tour.originalCancelled()).isTrue();

        // Confirm everything before cancelling anything: cancellations are the point of no return.
        List<String> writes = suppliers.calls.stream().filter(c -> c.startsWith("confirm") || c.startsWith("cancel")).toList();
        assertThat(writes).hasSize(4);
        assertThat(writes.subList(0, 2)).allMatch(c -> c.startsWith("confirm"));
        assertThat(writes.subList(2, 4)).containsExactlyInAnyOrder("cancel COACH COACH-REF-1", "cancel TOUR TOUR-REF-1");

        assertThat(progress()).extracting(p -> p.step() + ":" + p.stepStatus()).containsExactly(
                "FIND_ALTERNATIVES:STARTED", "FIND_ALTERNATIVES:SUCCEEDED",
                "HOLD_HOTEL:STARTED", "HOLD_HOTEL:SKIPPED",
                "HOLD_TOUR:STARTED", "HOLD_TOUR:SUCCEEDED",
                "REASSIGN_GUIDE:STARTED", "REASSIGN_GUIDE:SKIPPED",
                "REASSIGN_COACH:STARTED", "REASSIGN_COACH:SUCCEEDED",
                "CONFIRM_ALL:STARTED", "CONFIRM_ALL:SUCCEEDED");
        assertThat(progress()).extracting(SagaEvent.Progress::sequence).containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L);
        assertThat(repository.outbox().getLast()).isInstanceOfSatisfying(SagaEvent.Finished.class,
                f -> assertThat(f.outcome()).isEqualTo(OutcomeStatus.REBOOKED));
        assertThat(finished).singleElement().asString().startsWith("REBOOKED");
        assertThat(repository.currentItems("BK-1")).containsKeys("C1", "T1");
    }

    @Test
    void onlyAFlightHitMeansNothingToDo() {
        Saga saga = run(request("imp-1", flightDelayed()));

        assertThat(saga.outcome()).contains(OutcomeStatus.NO_ACTION_NEEDED);
        assertThat(suppliers.calls).isEmpty();
    }

    @Test
    void anItemThatStartsAfterTheTravellerIsBackIsLeftAlone() {
        Saga saga = run(request("imp-1", knockOn(TOUR, TOUR.window().start().minusSeconds(60))));

        assertThat(saga.outcome()).contains(OutcomeStatus.NO_ACTION_NEEDED);
        assertThat(change(saga, "T1").note()).startsWith("still reachable");
    }

    @Test
    void aSoldOutFirstChoiceFallsBackToTheNextCandidate() {
        suppliers.soldOut.add(FakeSupplierGateway.offerId("TOUR-FCO-VATICAN", AVAILABLE));

        Saga saga = run(request("imp-1", knockOn(TOUR)));

        PlannedChange tour = change(saga, "T1");
        assertThat(saga.outcome()).contains(OutcomeStatus.REBOOKED);
        assertThat(tour.action()).isEqualTo(ChangeAction.REPLACED);
        assertThat(tour.chosen().supplierId()).isEqualTo("TOUR-OTHER");
    }

    @Test
    void everyCandidateSoldOutCompensatesEarlierHolds() {
        suppliers.soldOut.add(FakeSupplierGateway.offerId("TOUR-FCO-VATICAN", AVAILABLE));
        suppliers.soldOut.add(FakeSupplierGateway.offerId("TOUR-OTHER", AVAILABLE.plus(Duration.ofHours(1))));

        Saga saga = run(request("imp-1", knockOn(HOTEL), knockOn(TOUR)));

        assertThat(saga.outcome()).contains(OutcomeStatus.ROLLED_BACK);
        assertThat(saga.failedStep()).contains(SagaStep.HOLD_TOUR);
        assertThat(saga.failureReason()).hasValueSatisfying(r -> assertThat(r).contains("every alternative"));
        assertThat(suppliers.callsStartingWith("release")).containsExactly("release HOTEL HLD-1");
        assertThat(suppliers.callsStartingWith("cancel")).isEmpty();
        assertThat(change(saga, "H1").holdState()).isEqualTo(HoldState.RELEASED);
    }

    @Test
    void aSupplierBlipIsRetriedAfterABackoffWithoutBlockingTheThread() {
        suppliers.flaky.put(ItemType.TOUR, 1);
        Saga created = Saga.start(request("imp-1", knockOn(TOUR)), clock.instant());
        repository.create(created);

        Saga afterFirstRun = executor.advance(repository.find(created.id()).orElseThrow());

        assertThat(afterFirstRun.status()).isEqualTo(SagaStatus.RUNNING);
        assertThat(afterFirstRun.step()).isEqualTo(SagaStep.HOLD_TOUR);
        assertThat(afterFirstRun.nextAttemptAt()).contains(T0.plus(Duration.ofMillis(100)));
        assertThat(executor.advance(repository.find(created.id()).orElseThrow()).attempt()).isEqualTo(1);

        clock.advance(Duration.ofMillis(100));
        Saga done = executor.advance(repository.find(created.id()).orElseThrow());

        assertThat(done.outcome()).contains(OutcomeStatus.REBOOKED);
        assertThat(progress()).anySatisfy(p -> {
            assertThat(p.stepStatus()).isEqualTo(StepStatus.FAILED);
            assertThat(p.attempt()).isEqualTo(1);
        });
    }

    @Test
    void aTourOutageDuringSearchRollsBackWithNothingToRelease() {
        suppliers.down.add(ItemType.TOUR);

        Saga saga = run(request("imp-1", knockOn(HOTEL), knockOn(TOUR)));

        assertThat(saga.outcome()).contains(OutcomeStatus.ROLLED_BACK);
        assertThat(saga.failedStep()).contains(SagaStep.FIND_ALTERNATIVES);
        assertThat(suppliers.callsStartingWith("hold")).isEmpty();
        assertThat(suppliers.callsStartingWith("release")).isEmpty();
    }

    @Test
    void aTourOutageRollsBackTheHotelHold() {
        suppliers.downFor.put(ItemType.TOUR, Set.of("hold"));

        Saga saga = run(request("imp-1", knockOn(HOTEL), knockOn(TOUR)));

        assertThat(saga.status()).isEqualTo(SagaStatus.COMPENSATED);
        assertThat(saga.outcome()).contains(OutcomeStatus.ROLLED_BACK);
        assertThat(suppliers.callsStartingWith("unavailable hold TOUR")).hasSize(3);
        assertThat(suppliers.callsStartingWith("release")).containsExactly("release HOTEL HLD-1");
        assertThat(progress()).extracting(p -> p.step() + ":" + p.stepStatus())
                .endsWith("HOLD_TOUR:COMPENSATING", "HOLD_TOUR:COMPENSATED");
    }

    @Test
    void compensationThatCannotReleaseHandsOverToAPerson() {
        suppliers.downFor.put(ItemType.TOUR, Set.of("hold"));
        suppliers.downFor.put(ItemType.HOTEL, Set.of("release"));

        Saga saga = run(request("imp-1", knockOn(HOTEL), knockOn(TOUR)));

        assertThat(saga.status()).isEqualTo(SagaStatus.FAILED);
        assertThat(saga.outcome()).contains(OutcomeStatus.MANUAL_REVIEW);
        assertThat(suppliers.callsStartingWith("unavailable release HOTEL")).hasSize(2);
    }

    @Test
    void failingAfterAnOriginalWasCancelledNeedsAPersonNotACompensation() {
        suppliers.downFor.put(ItemType.TOUR, Set.of("cancel"));

        Saga saga = run(request("imp-1", knockOn(COACH), knockOn(TOUR)));

        assertThat(saga.outcome()).contains(OutcomeStatus.MANUAL_REVIEW);
        assertThat(change(saga, "C1").originalCancelled()).isTrue();
        assertThat(suppliers.callsStartingWith("release")).isEmpty();
    }

    @Test
    void anExpiredHoldAtConfirmationIsRolledBack() {
        suppliers.expiredAtConfirm.add(ItemType.TOUR);

        Saga done = run(request("imp-1", knockOn(COACH), knockOn(TOUR)));

        assertThat(done.outcome()).contains(OutcomeStatus.ROLLED_BACK);
        assertThat(done.failedStep()).contains(SagaStep.CONFIRM_ALL);
        // The coach was already confirmed: compensation cancels it by releasing the hold.
        assertThat(suppliers.callsStartingWith("release")).hasSize(2);
        assertThat(suppliers.callsStartingWith("cancel")).isEmpty();
    }

    @Test
    void aNoAlternativeItemWaitsForApprovalAndCanBeRejected() {
        suppliers.noOffers.add(ItemType.TOUR);

        Saga saga = run(request("imp-1", knockOn(TOUR)));

        assertThat(saga.status()).isEqualTo(SagaStatus.AWAITING_APPROVAL);
        assertThat(change(saga, "T1").action()).isEqualTo(ChangeAction.CANCELLED);
        assertThat(saga.isDue(clock.instant())).isFalse();

        saga.reject("agent-7", "customer prefers a refund", clock.instant());
        repository.save(saga);

        Saga rejected = repository.stored(saga.id());
        assertThat(rejected.outcome()).contains(OutcomeStatus.REJECTED);
        assertThat(suppliers.callsStartingWith("hold")).isEmpty();
    }

    @Test
    void anApprovedCancellationCancelsTheOriginalReservation() {
        suppliers.noOffers.add(ItemType.TOUR);
        Saga saga = run(request("imp-1", knockOn(TOUR), knockOn(COACH)));

        saga.approve("agent-7", "ok", clock.instant());
        repository.save(saga);
        Saga done = resume(saga.id());

        assertThat(done.outcome()).contains(OutcomeStatus.REBOOKED);
        assertThat(done.decision()).hasValueSatisfying(d -> assertThat(d.decidedBy()).isEqualTo("agent-7"));
        assertThat(suppliers.callsStartingWith("cancel")).contains("cancel TOUR TOUR-REF-1");
        assertThat(repository.currentItems("BK-1").get("T1").cancelled()).isTrue();
    }

    @Test
    void manyChangesNeedApprovalToo() {
        SagaExecutor strict = executor(1);
        Saga created = Saga.start(request("imp-1", knockOn(COACH), knockOn(TOUR)), clock.instant());
        repository.create(created);

        Saga saga = strict.advance(repository.find(created.id()).orElseThrow());

        assertThat(saga.status()).isEqualTo(SagaStatus.AWAITING_APPROVAL);
        assertThat(progress().getLast().detail()).contains("exceed the automatic limit of 1");
    }

    @Test
    void aStepRepeatedAfterACrashReusesItsHoldInsteadOfDoubleBooking() {
        // Crash right after the tour hold was placed, before that step's state was committed.
        repository.crashOnceWhen = s -> s.step() == SagaStep.REASSIGN_GUIDE;
        Saga created = Saga.start(request("imp-1", knockOn(TOUR)), clock.instant());
        repository.create(created);
        Saga crashing = repository.find(created.id()).orElseThrow();
        assertThatThrownBy(() -> executor.advance(crashing)).hasMessageContaining("simulated crash");
        assertThat(repository.stored(created.id()).step()).isEqualTo(SagaStep.HOLD_TOUR);

        Saga done = resume(created.id());

        assertThat(done.outcome()).contains(OutcomeStatus.REBOOKED);
        assertThat(suppliers.callsStartingWith("hold ")).hasSize(1);
        assertThat(suppliers.callsStartingWith("hold-replay")).hasSize(1);
    }

    @Test
    void aLaterImpactStartsFromWhatTheEarlierSagaBooked() {
        run(request("imp-1", knockOn(TOUR)));
        Instant movedTo = AVAILABLE;

        // The delay grows by 30 minutes: the tour already moved to AVAILABLE, still too early.
        Saga worse = run(request("imp-2", knockOn(TOUR, movedTo.plus(Duration.ofMinutes(30)))));
        // A smaller second impact: the moved tour is still fine.
        Saga milder = run(request("imp-3", knockOn(TOUR, movedTo.minus(Duration.ofMinutes(30)))));

        assertThat(worse.outcome()).contains(OutcomeStatus.REBOOKED);
        assertThat(change(worse, "T1").original().supplierReference()).startsWith("CNF-");
        assertThat(suppliers.callsStartingWith("cancel TOUR CNF-")).hasSize(1);
        assertThat(milder.outcome()).contains(OutcomeStatus.NO_ACTION_NEEDED);
    }

    @Test
    void backoffDoublesAndRespectsRetryAfterUpToTheCap() {
        var settings = new OrchestratorSettings(3, 2, Duration.ofMillis(100), Duration.ofSeconds(1), 3, 10);

        assertThat(settings.backoff(1, null)).isEqualTo(Duration.ofMillis(100));
        assertThat(settings.backoff(3, Duration.ZERO)).isEqualTo(Duration.ofMillis(400));
        assertThat(settings.backoff(1, Duration.ofMillis(700))).isEqualTo(Duration.ofMillis(700));
        assertThat(settings.backoff(1, Duration.ofSeconds(10))).isEqualTo(Duration.ofSeconds(1));
        assertThat(settings.backoff(30, null)).isEqualTo(Duration.ofSeconds(1));
    }
}
