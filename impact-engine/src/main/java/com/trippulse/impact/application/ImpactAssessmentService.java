package com.trippulse.impact.application;

import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.impact.ImpactAnalyzer;
import com.trippulse.domain.shared.Preconditions;
import com.trippulse.impact.application.port.out.ImpactMetrics;
import com.trippulse.impact.domain.AlertEpisode;
import com.trippulse.impact.domain.DeduplicationPolicy;
import com.trippulse.impact.domain.EpisodeDecision;
import com.trippulse.impact.domain.ImpactIds;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * The engine's use cases, free of Kafka. The stream processors own the state stores and call
 * these methods. Every business decision is made here or in the domain, so it is unit-testable
 * without a broker or a topology.
 */
public final class ImpactAssessmentService {

    private final DeduplicationPolicy policy;
    private final ImpactAnalyzer analyzer;
    private final Clock clock;
    private final ImpactMetrics metrics;

    public ImpactAssessmentService(DeduplicationPolicy policy, ImpactAnalyzer analyzer, Clock clock, ImpactMetrics metrics) {
        this.policy = Preconditions.requireNonNull(policy, "policy");
        this.analyzer = Preconditions.requireNonNull(analyzer, "analyzer");
        this.clock = Preconditions.requireNonNull(clock, "clock");
        this.metrics = Preconditions.requireNonNull(metrics, "metrics");
    }

    /** An alert arrived: fold it into its episode. */
    public EpisodeDecision onAlert(Optional<AlertEpisode> current, Disruption alert, Instant ingestedAt) {
        EpisodeDecision decision = policy.decide(current, alert, ingestedAt);
        metrics.alert(alert.type(), decision.label());
        return decision;
    }

    /** Assess one booking against one episode. Empty if the booking is not hit. */
    public Optional<BookingImpact> assess(AlertEpisode episode, Booking booking) {
        return analyzer.assess(episode.effective(), booking, clock.instant())
                .map(assessment -> {
                    metrics.impact(assessment.severity().band());
                    return new BookingImpact(ImpactIds.of(episode, booking.id(), booking.version()),
                            episode, booking.version(), assessment);
                });
    }

    /** A booking that arrives now can only be hit by an episode still in effect. */
    public boolean isInEffect(AlertEpisode episode) {
        return episode.inEffectAt(clock.instant());
    }

    /** An episode that can be removed from state. */
    public boolean isExpired(AlertEpisode episode) {
        return episode.expiredAt(clock.instant(), policy.quietPeriod());
    }

    /** Called once per alert whose assessment published at least one impact. */
    public void assessmentCompleted(AlertEpisode episode) {
        metrics.assessmentLatency(Duration.between(episode.effectiveIngestedAt(), clock.instant()));
    }
}
