package com.trippulse.comms.domain;

import com.trippulse.comms.TestFacts;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RiskFlagsTest {

    @Test
    void aCleanRebookingFlagsOnlyTheTimeThatMoved() {
        assertThat(RiskFlags.of(TestFacts.outcome(OutcomeStatus.REBOOKED))).containsExactly(RiskFlags.NEW_TIME_DIFFERS);
    }

    @Test
    void manualReviewIsTheRiskiestOutcome() {
        assertThat(RiskFlags.of(TestFacts.outcome(OutcomeStatus.MANUAL_REVIEW)))
                .containsExactly(RiskFlags.TRIP_STILL_AFFECTED, RiskFlags.ORIGINAL_RESERVATIONS_UNCERTAIN);
    }

    @Test
    void aRollbackLeavesTheTripAffectedAndIgnoresThePlannedChanges() {
        assertThat(RiskFlags.of(TestFacts.outcome(OutcomeStatus.ROLLED_BACK))).containsExactly(RiskFlags.TRIP_STILL_AFFECTED);
    }

    @Test
    void criticalSeverityIsAlwaysFlagged() {
        OutcomeFacts f = TestFacts.outcome(OutcomeStatus.REJECTED);
        OutcomeFacts critical = new OutcomeFacts(f.outcomeId(), f.sagaId(), f.bookingId(), f.impactId(), f.disruptionId(),
                f.disruptionType(), f.disruptionScopeKey(), f.disruptionWindow(), "CRITICAL", f.status(), f.customer(),
                f.changes(), f.failedStep(), f.failureReason(), f.disruptionIngestedAt(), f.decidedAt());

        assertThat(RiskFlags.of(critical)).containsExactly(RiskFlags.TRIP_STILL_AFFECTED, RiskFlags.CRITICAL_SEVERITY);
    }

    @Test
    void theMessageIdFollowsTheOutcomeId() {
        assertThat(MessageIds.forOutcome("out-1")).isEqualTo(MessageIds.forOutcome("out-1"))
                .isNotEqualTo(MessageIds.forOutcome("out-2"));
    }
}
