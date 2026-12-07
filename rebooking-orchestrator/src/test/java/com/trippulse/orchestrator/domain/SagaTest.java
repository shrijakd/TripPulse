package com.trippulse.orchestrator.domain;

import com.trippulse.domain.shared.TimeWindow;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static com.trippulse.orchestrator.Fixtures.T0;
import static com.trippulse.orchestrator.Fixtures.TOUR;
import static com.trippulse.orchestrator.Fixtures.knockOn;
import static com.trippulse.orchestrator.Fixtures.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SagaTest {

    static final Candidate SAME = new Candidate("OFR-1", TOUR.supplierId(), "Same", new TimeWindow(T0.plus(Duration.ofHours(9)), T0.plus(Duration.ofHours(12))));

    static Saga planned(int maxAuto, PlannedChange... changes) {
        Saga saga = Saga.start(request("imp-1", knockOn(TOUR)), T0);
        saga.beginAttempt(T0);
        saga.planned(List.of(changes), maxAuto, T0);
        return saga;
    }

    @Test
    void oneSagaPerImpactWithDeterministicIds() {
        Saga a = Saga.start(request("imp-1", knockOn(TOUR)), T0);
        Saga b = Saga.start(request("imp-1", knockOn(TOUR)), T0.plusSeconds(5));

        assertThat(a.id()).isEqualTo(b.id()).isEqualTo(Saga.idFor("imp-1"));
        assertThat(a.pendingEvents()).singleElement().isInstanceOfSatisfying(SagaEvent.Progress.class, p -> {
            assertThat(p.stepStatus()).isEqualTo(StepStatus.STARTED);
            assertThat(p.sagaStatus()).isEqualTo(SagaStatus.STARTED);
            assertThat(p.sequence()).isEqualTo(1);
        });
        assertThat(a.pendingEvents().getFirst().eventId()).isEqualTo(b.pendingEvents().getFirst().eventId());
    }

    @Test
    void theFirstAttemptOfTheFirstStepIsNotAnnouncedTwice() {
        Saga saga = Saga.start(request("imp-1", knockOn(TOUR)), T0);
        saga.drainEvents();

        saga.beginAttempt(T0);

        assertThat(saga.status()).isEqualTo(SagaStatus.RUNNING);
        assertThat(saga.pendingEvents()).isEmpty();
    }

    @Test
    void stepsRunInOrderAndTheLastSuccessCompletesTheSaga() {
        Saga saga = planned(3, PlannedChange.move(TOUR, List.of(SAME), ""));
        for (SagaStep expected : List.of(SagaStep.HOLD_HOTEL, SagaStep.HOLD_TOUR, SagaStep.REASSIGN_GUIDE,
                SagaStep.REASSIGN_COACH, SagaStep.CONFIRM_ALL)) {
            assertThat(saga.step()).isEqualTo(expected);
            saga.beginAttempt(T0);
            saga.stepSucceeded("ok", T0);
        }

        assertThat(saga.status()).isEqualTo(SagaStatus.COMPLETED);
        assertThat(saga.outcome()).contains(OutcomeStatus.REBOOKED);
        assertThat(saga.completedAt()).contains(T0);
        assertThat(saga.pendingEvents().getLast()).isInstanceOf(SagaEvent.Finished.class);
    }

    @Test
    void retryableFailureWaitsThenTheLastAttemptCompensates() {
        Saga saga = planned(3, PlannedChange.move(TOUR, List.of(SAME), ""));
        Instant retryAt = T0.plusSeconds(1);

        saga.beginAttempt(T0);
        saga.stepFailed("blip", true, retryAt, 2, T0);
        assertThat(saga.status()).isEqualTo(SagaStatus.RUNNING);
        assertThat(saga.isDue(T0)).isFalse();
        assertThat(saga.isDue(retryAt)).isTrue();

        saga.beginAttempt(retryAt);
        saga.stepFailed("blip again", true, retryAt.plusSeconds(1), 2, retryAt);

        assertThat(saga.status()).isEqualTo(SagaStatus.COMPENSATING);
        assertThat(saga.failedStep()).contains(SagaStep.HOLD_HOTEL);
        assertThat(saga.failureReason()).contains("blip again");
        assertThat(saga.isDue(retryAt)).isTrue();
    }

    @Test
    void compensationEndsRolledBackOrInManualReview() {
        Saga ok = planned(3, PlannedChange.move(TOUR, List.of(SAME), ""));
        ok.beginAttempt(T0);
        ok.stepFailed("sold out", false, null, 3, T0);
        ok.beginAttempt(T0);
        ok.compensated(T0);
        assertThat(ok.outcome()).contains(OutcomeStatus.ROLLED_BACK);

        Saga stuck = planned(3, PlannedChange.move(TOUR, List.of(SAME), ""));
        stuck.beginAttempt(T0);
        stuck.stepFailed("sold out", false, null, 3, T0);
        stuck.beginAttempt(T0);
        stuck.compensationFailed("release failed", true, T0.plusSeconds(1), 1, T0);
        assertThat(stuck.status()).isEqualTo(SagaStatus.FAILED);
        assertThat(stuck.outcome()).contains(OutcomeStatus.MANUAL_REVIEW);
        assertThat(stuck.failureReason()).hasValueSatisfying(r -> assertThat(r).contains("sold out").contains("release failed"));
    }

    @Test
    void nothingToChangeFinishesImmediately() {
        Saga saga = planned(3, PlannedChange.unchanged(TOUR, "fine"));

        assertThat(saga.outcome()).contains(OutcomeStatus.NO_ACTION_NEEDED);
    }

    @Test
    void cancellationsAndLargePlansWaitForApproval() {
        Saga cancels = planned(3, PlannedChange.cancelled(TOUR, "none"));
        Saga large = planned(0, PlannedChange.move(TOUR, List.of(SAME), ""));

        assertThat(cancels.status()).isEqualTo(SagaStatus.AWAITING_APPROVAL);
        assertThat(cancels.isDue(T0.plusSeconds(3600))).isFalse();
        assertThat(large.status()).isEqualTo(SagaStatus.AWAITING_APPROVAL);
    }

    @Test
    void onlyAWaitingSagaCanBeApprovedOrRejected() {
        Saga waiting = planned(3, PlannedChange.cancelled(TOUR, "none"));
        waiting.approve("agent", "fine", T0);
        assertThat(waiting.status()).isEqualTo(SagaStatus.RUNNING);
        assertThat(waiting.step()).isEqualTo(SagaStep.HOLD_HOTEL);

        assertThatThrownBy(() -> waiting.approve("agent", "again", T0)).isInstanceOf(IllegalSagaTransitionException.class);
        assertThatThrownBy(() -> waiting.reject("agent", "no", T0)).isInstanceOf(IllegalSagaTransitionException.class);
    }

    @Test
    void rejectionEndsTheSaga() {
        Saga saga = planned(3, PlannedChange.cancelled(TOUR, "none"));
        saga.reject("agent", "refund instead", T0);

        assertThat(saga.status()).isEqualTo(SagaStatus.REJECTED);
        assertThat(saga.outcome()).contains(OutcomeStatus.REJECTED);
        assertThat(saga.decision()).hasValueSatisfying(d -> assertThat(d.approved()).isFalse());
    }

    @Test
    void updatingAnItemThatIsNotPlannedIsABug() {
        Saga saga = planned(3, PlannedChange.move(TOUR, List.of(SAME), ""));

        assertThatThrownBy(() -> saga.update(PlannedChange.unchanged(com.trippulse.orchestrator.Fixtures.HOTEL, ""), T0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void markPersistedClearsEventsAndBumpsTheVersion() {
        Saga saga = Saga.start(request("imp-1", knockOn(TOUR)), T0);
        saga.markPersisted(1);

        assertThat(saga.pendingEvents()).isEmpty();
        assertThat(saga.version()).isEqualTo(1);
        assertThatThrownBy(() -> saga.markPersisted(1)).isInstanceOf(IllegalArgumentException.class);
    }
}
