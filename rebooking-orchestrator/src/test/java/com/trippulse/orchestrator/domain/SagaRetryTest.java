package com.trippulse.orchestrator.domain;

import com.trippulse.domain.shared.TimeWindow;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static com.trippulse.orchestrator.Fixtures.T0;
import static com.trippulse.orchestrator.Fixtures.TOUR;
import static com.trippulse.orchestrator.Fixtures.knockOn;
import static com.trippulse.orchestrator.Fixtures.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SagaRetryTest {

    static final Candidate SAME = new Candidate("OFR-1", TOUR.supplierId(), "Same",
            new TimeWindow(T0.plus(Duration.ofHours(9)), T0.plus(Duration.ofHours(12))));

    static Saga running() {
        Saga saga = Saga.start(request("imp-1", knockOn(TOUR)), T0);
        saga.beginAttempt(T0);
        saga.planned(List.of(PlannedChange.move(TOUR, List.of(SAME), "")), 3, T0);
        saga.beginAttempt(T0);
        return saga;
    }

    static Saga rolledBack() {
        Saga saga = running();
        saga.stepFailed("tour supplier down", false, null, 3, T0);
        saga.beginAttempt(T0);
        saga.compensated(T0);
        return saga;
    }

    static Saga inManualReview() {
        Saga saga = running();
        saga.stepFailed("sold out", false, null, 3, T0);
        saga.beginAttempt(T0);
        saga.compensationFailed("release failed", false, null, 1, T0);
        return saga;
    }

    static Saga rebooked() {
        Saga saga = running();
        while (!saga.status().isTerminal()) {
            saga.stepSucceeded("ok", T0);
            if (!saga.status().isTerminal()) {
                saga.beginAttempt(T0);
            }
        }
        return saga;
    }

    @Test
    void theRetryPolicyFollowsHowTheSagaEnded() {
        Saga rejected = Saga.start(request("imp-1", knockOn(TOUR)), T0);
        rejected.beginAttempt(T0);
        rejected.planned(List.of(PlannedChange.cancelled(TOUR, "none")), 3, T0);
        assertThat(rejected.retryPolicy()).isEqualTo(RetryPolicy.NOT_RETRYABLE);   // awaiting approval
        rejected.reject("agent-1", null, T0);

        assertThat(rolledBack().retryPolicy()).isEqualTo(RetryPolicy.SAFE);
        assertThat(rejected.retryPolicy()).isEqualTo(RetryPolicy.SAFE);
        assertThat(inManualReview().retryPolicy()).isEqualTo(RetryPolicy.NEEDS_REVIEW);
        assertThat(running().retryPolicy()).isEqualTo(RetryPolicy.NOT_RETRYABLE);
        assertThat(rebooked().retryPolicy()).isEqualTo(RetryPolicy.NOT_RETRYABLE);
    }

    @Test
    void aRetryIsANewSagaForTheSameImpactStartingFromScratch() {
        Saga previous = rolledBack();

        Saga next = Saga.retry(previous, "agent-7", "  supplier is back  ", T0.plusSeconds(60));

        assertThat(next.id()).isNotEqualTo(previous.id()).isEqualTo(Saga.idFor("imp-1", 1));
        assertThat(next.impactId()).isEqualTo(previous.impactId());
        assertThat(next.request()).isEqualTo(previous.request());
        assertThat(next.status()).isEqualTo(SagaStatus.STARTED);
        assertThat(next.step()).isEqualTo(SagaStep.FIND_ALTERNATIVES);
        assertThat(next.plan()).isEmpty();
        assertThat(next.round()).isEqualTo(1);
        assertThat(next.retry()).hasValueSatisfying(r -> {
            assertThat(r.retryOf()).isEqualTo(previous.id());
            assertThat(r.requestedBy()).isEqualTo("agent-7");
            assertThat(r.note()).isEqualTo("supplier is back");
        });
        assertThat(next.pendingEvents()).singleElement().isInstanceOfSatisfying(SagaEvent.Progress.class, p ->
                assertThat(p.detail()).contains("retry 1 of saga " + previous.id()).contains("agent-7"));
        // The previous saga is untouched: a finished saga is never reopened.
        assertThat(previous.status()).isEqualTo(SagaStatus.COMPENSATED);
    }

    @Test
    void roundsCountUpAndIdsAreDeterministicSoADoubleClickCollides() {
        Saga previous = rolledBack();
        Saga first = Saga.retry(previous, "agent-7", null, T0);
        Saga sameClickAgain = Saga.retry(previous, "agent-8", null, T0.plusSeconds(1));

        assertThat(sameClickAgain.id()).isEqualTo(first.id());
        assertThat(Saga.idFor("imp-1", 0)).isEqualTo(Saga.idFor("imp-1"));
        assertThat(Saga.idFor("imp-1", 2)).isNotEqualTo(Saga.idFor("imp-1", 1));
    }

    @Test
    void aRetriedSagaReportsItsOwnOutcomeWithItsOwnEventId() {
        Saga original = rolledBack();
        SagaEvent.Finished firstOutcome = (SagaEvent.Finished) original.pendingEvents().getLast();

        Saga retry = Saga.retry(original, "agent-7", null, T0);
        retry.beginAttempt(T0);
        retry.planned(List.of(PlannedChange.move(TOUR, List.of(SAME), "")), 3, T0);
        retry.beginAttempt(T0);
        retry.stepFailed("still down", false, null, 3, T0);
        retry.beginAttempt(T0);
        retry.compensated(T0);
        SagaEvent.Finished secondOutcome = (SagaEvent.Finished) retry.pendingEvents().getLast();

        assertThat(secondOutcome.eventId()).isNotEqualTo(firstOutcome.eventId());
        assertThat(Saga.retry(retry, "agent-7", null, T0).round()).isEqualTo(2);
    }

    @Test
    void unfinishedOrSuccessfulSagasCannotBeRetried() {
        assertThatThrownBy(() -> Saga.retry(running(), "agent-7", null, T0))
                .isInstanceOf(IllegalSagaTransitionException.class).hasMessageContaining("RUNNING");
        assertThatThrownBy(() -> Saga.retry(rebooked(), "agent-7", null, T0))
                .isInstanceOf(IllegalSagaTransitionException.class).hasMessageContaining("REBOOKED");
    }

    @Test
    void theDomainAllowsAManualReviewRetryButSomeoneMustSayWho() {
        Saga next = Saga.retry(inManualReview(), "admin-1", "checked with suppliers", T0);
        assertThat(next.round()).isEqualTo(1);

        assertThatThrownBy(() -> Saga.retry(inManualReview(), " ", null, T0)).isInstanceOf(IllegalArgumentException.class);
    }
}
