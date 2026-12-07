package com.trippulse.impact.domain;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static com.trippulse.impact.TestData.T0;
import static com.trippulse.impact.TestData.at;
import static com.trippulse.impact.TestData.closure;
import static com.trippulse.impact.TestData.domain;
import static com.trippulse.impact.TestData.hours;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AlertEpisodeTest {

    private static final Duration QUIET = Duration.ofMinutes(30);

    /** Closure from T0+1h to T0+7h, announced at T0. */
    private final AlertEpisode episode = AlertEpisode.open(domain(closure("c1", at(hours(1)), at(hours(7)), T0)), T0);

    @Test
    void inEffectUntilTheWindowEnds() {
        assertThat(episode.inEffectAt(T0)).as("announced in advance").isTrue();
        assertThat(episode.inEffectAt(at(hours(6.9)))).isTrue();
        assertThat(episode.inEffectAt(at(hours(7)))).as("half-open window").isFalse();
    }

    @Test
    void expiresOnlyWhenNeitherOpenForAlertsNorInEffect() {
        assertThat(episode.expiredAt(at(hours(3)), QUIET)).as("quiet but still in effect").isFalse();
        assertThat(episode.expiredAt(at(hours(7)), QUIET)).isTrue();

        AlertEpisode shortOne = AlertEpisode.open(domain(closure("c2", T0, T0.plusSeconds(60), T0)), T0);
        assertThat(shortOne.expiredAt(T0.plus(Duration.ofMinutes(10)), QUIET)).as("over, but still open for alerts").isFalse();
        assertThat(shortOne.expiredAt(T0.plus(Duration.ofMinutes(31)), QUIET)).isTrue();
    }

    @Test
    void validatesItsFields() {
        assertThatThrownBy(() -> new AlertEpisode("e", episode.effective(), T0, T0, T0, -1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AlertEpisode("e", episode.effective(), T0, T0, T0, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AlertEpisode(" ", episode.effective(), T0, T0, T0, 0, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
