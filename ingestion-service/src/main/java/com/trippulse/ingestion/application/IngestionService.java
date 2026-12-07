package com.trippulse.ingestion.application;

import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.ingestion.application.port.in.IngestFeedUseCase;
import com.trippulse.ingestion.application.port.out.DisruptionPublisher;
import com.trippulse.ingestion.application.port.out.IngestionMetrics;
import com.trippulse.ingestion.application.port.out.ReplayGuard;
import com.trippulse.ingestion.domain.feed.FeedMessage;
import com.trippulse.ingestion.domain.normalize.DisruptionNormalizer;
import com.trippulse.ingestion.domain.normalize.NormalizationResult;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/**
 * Normalise, de-duplicate, publish. A plain class, wired by Spring in the config package, so the
 * use case has no framework dependency.
 *
 * <p>Order matters. The replay guard is claimed <em>before</em> publishing, so two concurrent
 * deliveries of the same message cannot both publish. If the publish fails, the claim is released;
 * otherwise the feed's retry would be dropped as a "duplicate" and the disruption silently lost.
 */
public final class IngestionService implements IngestFeedUseCase {

    private final DisruptionNormalizer normalizer;
    private final ReplayGuard replayGuard;
    private final DisruptionPublisher publisher;
    private final IngestionMetrics metrics;
    private final Clock clock;

    public IngestionService(DisruptionNormalizer normalizer, ReplayGuard replayGuard, DisruptionPublisher publisher,
                            IngestionMetrics metrics, Clock clock) {
        this.normalizer = Objects.requireNonNull(normalizer);
        this.replayGuard = Objects.requireNonNull(replayGuard);
        this.publisher = Objects.requireNonNull(publisher);
        this.metrics = Objects.requireNonNull(metrics);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public IngestionResult ingest(FeedMessage message, DisruptionSource source) {
        Instant now = clock.instant();
        NormalizationResult normalized = normalizer.normalize(message, source, now);

        IngestionResult result = switch (normalized) {
            case NormalizationResult.Ignored ignored ->
                    IngestionResult.ignored(ignored.eventId().value(), ignored.reason());
            case NormalizationResult.Accepted accepted -> publishOnce(accepted, source, now);
        };
        metrics.recordOutcome(source, result.outcome());
        return result;
    }

    private IngestionResult publishOnce(NormalizationResult.Accepted accepted, DisruptionSource source, Instant now) {
        var eventId = accepted.eventId();
        if (!replayGuard.claim(eventId)) {
            return IngestionResult.duplicate(eventId.value());
        }
        try {
            publisher.publish(accepted.normalized(), now);
        } catch (RuntimeException e) {
            replayGuard.release(eventId);
            metrics.recordPublishFailure(source);
            throw e instanceof PublishFailedException pfe ? pfe
                    : new PublishFailedException("could not publish " + eventId, e);
        }
        return IngestionResult.published(eventId.value());
    }
}
