package com.trippulse.impact.domain;

import com.trippulse.avro.common.AlertLevel;
import com.trippulse.domain.disruption.Disruption;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static com.trippulse.impact.TestData.AZ0203;
import static com.trippulse.impact.TestData.BA0548;
import static com.trippulse.impact.TestData.T0;
import static com.trippulse.impact.TestData.at;
import static com.trippulse.impact.TestData.closure;
import static com.trippulse.impact.TestData.delay;
import static com.trippulse.impact.TestData.domain;
import static com.trippulse.impact.TestData.hours;
import static com.trippulse.impact.TestData.storm;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeduplicationPolicyTest {

    private static final Duration MIN_30 = Duration.ofMinutes(30);
    private final DeduplicationPolicy policy = new DeduplicationPolicy(MIN_30, MIN_30, MIN_30);

    private static Instant min(int m) {
        return T0.plus(Duration.ofMinutes(m));
    }

    private AlertEpisode opened(Disruption alert, Instant at) {
        return policy.decide(Optional.empty(), alert, at).episode();
    }

    @Test
    void firstAlertOpensAnEpisodeNamedAfterIt() {
        Disruption alert = domain(delay("e1", BA0548, 45, T0));

        EpisodeDecision decision = policy.decide(Optional.empty(), alert, T0);

        assertThat(decision).isInstanceOf(EpisodeDecision.Opened.class);
        assertThat(decision.triggersAssessment()).isTrue();
        AlertEpisode e = decision.episode();
        assertThat(e.episodeId()).isEqualTo("e1");
        assertThat(e.revision()).isZero();
        assertThat(e.alertCount()).isEqualTo(1);
        assertThat(e.openedAt()).isEqualTo(T0);
        assertThat(e.deduplicationKey()).isEqualTo("FLIGHT_DELAY|" + BA0548);
    }

    @Test
    void reIssuedWarningIsMergedNotReassessed() {
        AlertEpisode episode = opened(domain(storm("w1", AlertLevel.HIGH, T0)), T0);

        EpisodeDecision decision = policy.decide(Optional.of(episode), domain(storm("w2", AlertLevel.HIGH, min(15))), min(15));

        assertThat(decision).isInstanceOf(EpisodeDecision.Merged.class);
        assertThat(decision.triggersAssessment()).isFalse();
        assertThat(decision.episode().alertCount()).isEqualTo(2);
        assertThat(decision.episode().lastSeenAt()).isEqualTo(min(15));
        assertThat(decision.episode().effective().id().value()).as("effective alert unchanged").isEqualTo("w1");
        assertThat(decision.episode().revision()).isZero();
    }

    @Test
    void warningsEvery15MinutesKeepOneEpisodeAlive() {
        AlertEpisode episode = opened(domain(storm("w1", AlertLevel.HIGH, T0)), T0);
        for (int i = 1; i <= 8; i++) {                                  // two hours of re-issues
            episode = policy.decide(Optional.of(episode), domain(storm("w" + (i + 1), AlertLevel.HIGH, min(15 * i))),
                    min(15 * i)).episode();
        }
        assertThat(episode.episodeId()).isEqualTo("w1");
        assertThat(episode.alertCount()).isEqualTo(9);
    }

    @Test
    void alertAfterTheQuietPeriodOpensANewEpisode() {
        AlertEpisode episode = opened(domain(storm("w1", AlertLevel.HIGH, T0)), T0);

        EpisodeDecision atEdge = policy.decide(Optional.of(episode), domain(storm("w2", AlertLevel.HIGH, min(30))), min(30));
        EpisodeDecision after = policy.decide(Optional.of(episode), domain(storm("w3", AlertLevel.HIGH, min(31))), min(31));

        assertThat(atEdge).isInstanceOf(EpisodeDecision.Merged.class);
        assertThat(after).isInstanceOf(EpisodeDecision.Opened.class);
        assertThat(after.episode().episodeId()).isEqualTo("w3");
    }

    @Test
    void higherAlertLevelEscalates() {
        AlertEpisode episode = opened(domain(storm("w1", AlertLevel.MODERATE, T0)), T0);

        EpisodeDecision decision = policy.decide(Optional.of(episode), domain(storm("w2", AlertLevel.HIGH, min(15))), min(15));

        assertThat(decision).isInstanceOfSatisfying(EpisodeDecision.Escalated.class,
                d -> assertThat(d.reason()).isEqualTo("alert level MODERATE -> HIGH"));
        AlertEpisode e = decision.episode();
        assertThat(e.episodeId()).as("same episode").isEqualTo("w1");
        assertThat(e.revision()).isEqualTo(1);
        assertThat(e.effective().id().value()).isEqualTo("w2");
        assertThat(e.effectiveIngestedAt()).isEqualTo(min(15));
        assertThat(e.openedAt()).isEqualTo(T0);
    }

    @Test
    void delayGrowingByTheStepEscalatesButSmallDriftMerges() {
        // 60, 85 and 90 min are all MODERATE, so only the delay itself can escalate
        AlertEpisode episode = opened(domain(delay("d1", BA0548, 60, T0)), T0);

        assertThat(policy.decide(Optional.of(episode), domain(delay("d2", BA0548, 85, min(5))), min(5)))
                .as("+25 min").isInstanceOf(EpisodeDecision.Merged.class);
        assertThat(policy.decide(Optional.of(episode), domain(delay("d3", BA0548, 90, min(5))), min(5)))
                .as("+30 min").isInstanceOfSatisfying(EpisodeDecision.Escalated.class,
                        d -> assertThat(d.reason()).isEqualTo("delay 60 -> 90 min"));
    }

    @Test
    void cascadeOfThreeSlipsGivesThreeRevisions() {
        EpisodeDecision first = policy.decide(Optional.empty(), domain(delay("d1", BA0548, 45, T0)), T0);
        EpisodeDecision second = policy.decide(Optional.of(first.episode()), domain(delay("d2", BA0548, 120, min(10))), min(10));
        EpisodeDecision third = policy.decide(Optional.of(second.episode()), domain(delay("d3", BA0548, 210, min(20))), min(20));

        assertThat(third.episode().revision()).isEqualTo(2);
        assertThat(third.episode().alertCount()).isEqualTo(3);
        assertThat(third.episode().effective().delay()).isEqualTo(Duration.ofMinutes(210));
    }

    @Test
    void improvementIsMergedNotEscalated() {
        AlertEpisode episode = opened(domain(delay("d1", BA0548, 180, T0)), T0);

        EpisodeDecision decision = policy.decide(Optional.of(episode), domain(delay("d2", BA0548, 60, min(5))), min(5));

        assertThat(decision).isInstanceOf(EpisodeDecision.Merged.class);
        assertThat(decision.episode().effective().delay()).as("keeps acting on the worse estimate")
                .isEqualTo(Duration.ofMinutes(180));
    }

    @Test
    void extendedClosureEscalates() {
        AlertEpisode episode = opened(domain(closure("c1", at(hours(1)), at(hours(7)), T0)), T0);

        EpisodeDecision longer = policy.decide(Optional.of(episode),
                domain(closure("c2", at(hours(1)), at(hours(9)), min(10))), min(10));
        EpisodeDecision slightlyLonger = policy.decide(Optional.of(episode),
                domain(closure("c3", at(hours(1)), at(hours(7)).plusSeconds(600), min(10))), min(10));

        assertThat(longer).isInstanceOf(EpisodeDecision.Escalated.class);
        assertThat(slightlyLonger).isInstanceOf(EpisodeDecision.Merged.class);
    }

    @Test
    void redeliveryOfTheEffectiveOrOpeningAlertIsAReplay() {
        Disruption opening = domain(delay("d1", BA0548, 45, T0));
        AlertEpisode episode = opened(opening, T0);
        AlertEpisode escalated = policy.decide(Optional.of(episode), domain(delay("d2", BA0548, 120, min(5))), min(5)).episode();

        assertThat(policy.decide(Optional.of(escalated), opening, min(6))).isInstanceOf(EpisodeDecision.Replayed.class);
        EpisodeDecision replayOfLatest = policy.decide(Optional.of(escalated), domain(delay("d2", BA0548, 120, min(5))), min(7));
        assertThat(replayOfLatest).isInstanceOf(EpisodeDecision.Replayed.class);
        assertThat(replayOfLatest.episode()).isSameAs(escalated);
        assertThat(replayOfLatest.triggersAssessment()).isFalse();
    }

    @Test
    void lateArrivingAlertNeverMovesLastSeenBackwards() {
        AlertEpisode episode = opened(domain(storm("w1", AlertLevel.HIGH, min(20))), min(20));

        AlertEpisode merged = policy.decide(Optional.of(episode), domain(storm("w0", AlertLevel.HIGH, min(5))), min(5)).episode();

        assertThat(merged.lastSeenAt()).isEqualTo(min(20));
    }

    @Test
    void rejectsAnAlertFromAnotherEpisode() {
        AlertEpisode episode = opened(domain(delay("d1", BA0548, 45, T0)), T0);

        assertThatThrownBy(() -> policy.decide(Optional.of(episode), domain(delay("x", AZ0203, 45, T0)), T0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not belong");
    }

    @Test
    void rejectsNonPositiveDurations() {
        assertThatThrownBy(() -> new DeduplicationPolicy(Duration.ZERO, MIN_30, MIN_30))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
