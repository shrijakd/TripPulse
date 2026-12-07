package com.trippulse.impact.application;

import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.impact.ImpactAnalyzer;
import com.trippulse.domain.impact.ImpactKind;
import com.trippulse.impact.MutableClock;
import com.trippulse.impact.RecordingMetrics;
import com.trippulse.impact.adapter.avro.AvroMapping;
import com.trippulse.impact.domain.AlertEpisode;
import com.trippulse.impact.domain.DeduplicationPolicy;
import com.trippulse.impact.domain.EpisodeDecision;
import com.trippulse.impact.domain.ImpactIds;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;

import static com.trippulse.impact.TestData.AZ0203;
import static com.trippulse.impact.TestData.BA0548;
import static com.trippulse.impact.TestData.T0;
import static com.trippulse.impact.TestData.at;
import static com.trippulse.impact.TestData.closure;
import static com.trippulse.impact.TestData.delay;
import static com.trippulse.impact.TestData.domain;
import static com.trippulse.impact.TestData.hours;
import static com.trippulse.impact.TestData.romeTrip;
import static org.assertj.core.api.Assertions.assertThat;

class ImpactAssessmentServiceTest {

    private final MutableClock clock = new MutableClock(T0);
    private final RecordingMetrics metrics = new RecordingMetrics();
    private final ImpactAssessmentService service = new ImpactAssessmentService(
            new DeduplicationPolicy(Duration.ofMinutes(30), Duration.ofMinutes(30), Duration.ofMinutes(30)),
            new ImpactAnalyzer(), clock, metrics);
    private final Booking rome = AvroMapping.toDomain(romeTrip("BK-1", 5));

    @Test
    void delayedFlightHitsTheFlightAndEverythingBeforeTheLateArrival() {
        AlertEpisode episode = service.onAlert(Optional.empty(), domain(delay("d1", BA0548, 180, T0)), T0).episode();

        BookingImpact impact = service.assess(episode, rome).orElseThrow();

        assertThat(impact.impactId()).isEqualTo(ImpactIds.of(episode, rome.id(), 5));
        assertThat(impact.bookingVersion()).isEqualTo(5);
        assertThat(impact.assessment().assessedAt()).isEqualTo(T0);
        // lands T0+7h30, +90 min connection = T0+9h: coach, hotel check-in and tour are all missed
        assertThat(impact.assessment().affectedItems())
                .extracting(a -> a.itemId().value() + ":" + a.kind())
                .containsExactly("F1:" + ImpactKind.DIRECT, "C1:" + ImpactKind.KNOCK_ON,
                        "H1:" + ImpactKind.KNOCK_ON, "T1:" + ImpactKind.KNOCK_ON);
        assertThat(metrics.events).contains("alert FLIGHT_DELAY opened", "impact " + impact.assessment().severity().band());
    }

    @Test
    void bookingOnAnotherFlightIsNotHit() {
        AlertEpisode episode = service.onAlert(Optional.empty(), domain(delay("d1", AZ0203, 180, T0)), T0).episode();

        assertThat(service.assess(episode, rome)).isEmpty();
        assertThat(metrics.count("impact")).isZero();
    }

    @Test
    void urgencyIsScoredAgainstTheClock() {
        AlertEpisode episode = service.onAlert(Optional.empty(), domain(delay("d1", BA0548, 180, T0)), T0).episode();
        int now = service.assess(episode, rome).orElseThrow().assessment().severity().value();

        clock.set(T0.minus(Duration.ofDays(3)));
        int daysAhead = service.assess(episode, rome).orElseThrow().assessment().severity().value();

        assertThat(now).isGreaterThan(daysAhead);
    }

    @Test
    void episodeIsInEffectUntilItsWindowEndsAndExpiresAfterTheQuietPeriod() {
        EpisodeDecision decision = service.onAlert(Optional.empty(), domain(closure("c1", at(hours(1)), at(hours(7)), T0)), T0);
        AlertEpisode episode = decision.episode();

        assertThat(service.isInEffect(episode)).isTrue();
        assertThat(service.isExpired(episode)).isFalse();

        clock.set(at(hours(7)));
        assertThat(service.isInEffect(episode)).isFalse();
        assertThat(service.isExpired(episode)).isTrue();
    }

    @Test
    void latencyIsMeasuredFromIngestion() {
        AlertEpisode episode = service.onAlert(Optional.empty(), domain(delay("d1", BA0548, 180, T0)), T0).episode();
        clock.advance(Duration.ofMillis(250));

        service.assessmentCompleted(episode);

        assertThat(metrics.events).contains("latency");
    }
}
