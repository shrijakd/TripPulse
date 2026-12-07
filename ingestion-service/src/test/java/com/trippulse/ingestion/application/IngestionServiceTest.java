package com.trippulse.ingestion.application;

import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.domain.shared.DisruptionId;
import com.trippulse.ingestion.application.port.out.DisruptionPublisher;
import com.trippulse.ingestion.application.port.out.IngestionMetrics;
import com.trippulse.ingestion.application.port.out.ReplayGuard;
import com.trippulse.ingestion.domain.normalize.DisruptionNormalizer;
import com.trippulse.ingestion.domain.normalize.FeedRules;
import com.trippulse.ingestion.domain.normalize.NormalizedDisruption;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.trippulse.ingestion.FeedSamples.NOW;
import static com.trippulse.ingestion.FeedSamples.delayed;
import static com.trippulse.ingestion.FeedSamples.onTime;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Uses hand-written fakes for the ports: the use case is tested without Kafka, Redis or Spring. */
class IngestionServiceTest {

    static final class FakePublisher implements DisruptionPublisher {
        final List<NormalizedDisruption> published = new ArrayList<>();
        final List<Instant> ingestedAt = new ArrayList<>();
        int failuresLeft;

        @Override
        public void publish(NormalizedDisruption disruption, Instant at) {
            if (failuresLeft > 0) {
                failuresLeft--;
                throw new PublishFailedException("broker down", new RuntimeException());
            }
            published.add(disruption);
            ingestedAt.add(at);
        }
    }

    static final class FakeReplayGuard implements ReplayGuard {
        final Set<DisruptionId> claimed = new HashSet<>();

        @Override
        public boolean claim(DisruptionId eventId) {
            return claimed.add(eventId);
        }

        @Override
        public void release(DisruptionId eventId) {
            claimed.remove(eventId);
        }
    }

    static final class FakeMetrics implements IngestionMetrics {
        final List<String> recorded = new ArrayList<>();

        @Override
        public void recordOutcome(DisruptionSource source, IngestionResult.Outcome outcome) {
            recorded.add(source + ":" + outcome);
        }

        @Override
        public void recordPublishFailure(DisruptionSource source) {
            recorded.add(source + ":PUBLISH_FAILED");
        }
    }

    private final FakePublisher publisher = new FakePublisher();
    private final FakeReplayGuard guard = new FakeReplayGuard();
    private final FakeMetrics metrics = new FakeMetrics();
    private final IngestionService service = new IngestionService(new DisruptionNormalizer(FeedRules.DEFAULTS),
            guard, publisher, metrics, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void publishesActionableMessagesStampedWithIngestionTime() {
        IngestionResult result = service.ingest(delayed("u1", Duration.ofHours(2)), DisruptionSource.FLIGHT_STATUS_FEED);

        assertThat(result.outcome()).isEqualTo(IngestionResult.Outcome.PUBLISHED);
        assertThat(result.reason()).isNull();
        assertThat(publisher.published).singleElement()
                .satisfies(n -> assertThat(n.disruption().id().value()).isEqualTo(result.eventId()));
        assertThat(publisher.ingestedAt).containsExactly(NOW);
        assertThat(metrics.recorded).containsExactly("FLIGHT_STATUS_FEED:PUBLISHED");
    }

    @Test
    void replayedMessageIsPublishedOnlyOnce() {
        IngestionResult first = service.ingest(delayed("u1", Duration.ofHours(2)), DisruptionSource.FLIGHT_STATUS_FEED);
        IngestionResult replay = service.ingest(delayed("u1", Duration.ofHours(2)), DisruptionSource.FLIGHT_STATUS_FEED);

        assertThat(replay.outcome()).isEqualTo(IngestionResult.Outcome.DUPLICATE);
        assertThat(replay.eventId()).isEqualTo(first.eventId());
        assertThat(publisher.published).hasSize(1);
    }

    @Test
    void ignoredMessagesNeitherClaimNorPublish() {
        IngestionResult result = service.ingest(onTime("u1"), DisruptionSource.FLIGHT_STATUS_FEED);

        assertThat(result.outcome()).isEqualTo(IngestionResult.Outcome.IGNORED);
        assertThat(result.reason()).isEqualTo("status ON_TIME needs no action");
        assertThat(guard.claimed).isEmpty();
        assertThat(publisher.published).isEmpty();
    }

    @Test
    void failedPublishReleasesTheClaimSoTheRetrySucceeds() {
        publisher.failuresLeft = 1;

        assertThatThrownBy(() -> service.ingest(delayed("u1", Duration.ofHours(2)), DisruptionSource.FLIGHT_STATUS_FEED))
                .isInstanceOf(PublishFailedException.class);
        assertThat(guard.claimed).isEmpty();
        assertThat(metrics.recorded).containsExactly("FLIGHT_STATUS_FEED:PUBLISH_FAILED");

        IngestionResult retry = service.ingest(delayed("u1", Duration.ofHours(2)), DisruptionSource.FLIGHT_STATUS_FEED);
        assertThat(retry.outcome()).isEqualTo(IngestionResult.Outcome.PUBLISHED);
        assertThat(publisher.published).hasSize(1);
    }

    @Test
    void unexpectedPublisherErrorsAreWrapped() {
        DisruptionPublisher exploding = (d, at) -> {
            throw new IllegalStateException("serializer bug");
        };
        IngestionService s = new IngestionService(new DisruptionNormalizer(FeedRules.DEFAULTS), guard, exploding,
                IngestionMetrics.NOOP, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> s.ingest(delayed("u1", Duration.ofHours(2)), DisruptionSource.SIMULATOR))
                .isInstanceOf(PublishFailedException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
        assertThat(guard.claimed).isEmpty();
    }
}
