package com.trippulse.impact.adapter.streams;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.impact.adapter.avro.AvroMapping;
import com.trippulse.impact.adapter.streams.state.EpisodeState;
import com.trippulse.impact.application.ImpactAssessmentService;
import com.trippulse.impact.domain.AlertEpisode;
import com.trippulse.impact.domain.EpisodeDecision;
import com.trippulse.observability.TraceHeaders;
import io.micrometer.tracing.Span;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.KeyValue;
import org.apache.kafka.streams.processor.PunctuationType;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueIterator;
import org.apache.kafka.streams.state.KeyValueStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The disruption side of the join. For each valid alert:
 * <ol>
 *   <li>fold it into its episode (open, escalate, merge or ignore a replay);</li>
 *   <li>if the episode opened or escalated, prefix-scan the booking index for the alert's impact
 *       key and assess every booking filed under it;</li>
 *   <li>publish one ImpactedBooking per booking hit.</li>
 * </ol>
 * A wall-clock punctuation removes episodes that are neither open nor in effect, so the episode
 * store stays bounded.
 */
final class DisruptionAssessor implements Processor<String, ParsedDisruption, String, ImpactedBooking> {

    private static final Logger log = LoggerFactory.getLogger(DisruptionAssessor.class);
    private static final StringSerializer KEYS = (StringSerializer) Serdes.String().serializer();

    private final ImpactAssessmentService service;
    private final Duration purgeInterval;
    private final TraceHeaders tracing;
    private ProcessorContext<String, ImpactedBooking> context;
    private KeyValueStore<String, EpisodeState> episodes;
    private KeyValueStore<String, BookingItinerary> index;

    DisruptionAssessor(ImpactAssessmentService service, Duration purgeInterval, TraceHeaders tracing) {
        this.service = service;
        this.purgeInterval = purgeInterval;
        this.tracing = tracing;
    }

    @Override
    public void init(ProcessorContext<String, ImpactedBooking> context) {
        this.context = context;
        this.episodes = context.getStateStore(StoreNames.ALERT_EPISODES);
        this.index = context.getStateStore(StoreNames.BOOKING_INDEX);
        context.schedule(purgeInterval, PunctuationType.WALL_CLOCK_TIME, now -> purgeExpiredEpisodes());
    }

    /**
     * One span per alert, continuing the trace the ingestion service started. Every impact it
     * produces names this span as its parent, so a trace runs feed -> impact engine -> saga.
     */
    @Override
    public void process(Record<String, ParsedDisruption> record) {
        Span span = tracing.continueTrace("impact assess", name -> ImpactRecords.header(record.headers(), name));
        try {
            assess(record, span);
        } catch (RuntimeException e) {
            span.error(e);
            throw e;
        } finally {
            span.end();
        }
    }

    private void assess(Record<String, ParsedDisruption> record, Span span) {
        Disruption alert = record.value().disruption();
        String impactKey = alert.scope().value();
        String episodeKey = StateKeys.episodeKey(impactKey, alert.type());
        span.tag("trippulse.impact_key", impactKey);
        span.tag("trippulse.disruption_id", alert.id().value());

        Optional<AlertEpisode> current = Optional.ofNullable(episodes.get(episodeKey)).map(EpisodeState::toDomain);
        EpisodeDecision decision = service.onAlert(current, alert, record.value().ingestedAt());
        span.tag("trippulse.decision", decision.label());
        if (decision instanceof EpisodeDecision.Replayed) {
            return;
        }
        AlertEpisode episode = decision.episode();
        episodes.put(episodeKey, EpisodeState.of(episode));
        if (decision instanceof EpisodeDecision.Escalated escalated) {
            log.info("Episode {} on {} escalated to revision {}: {}", episode.episodeId(), impactKey,
                    episode.revision(), escalated.reason());
        }
        if (!decision.triggersAssessment()) {
            return;
        }

        int published = 0;
        Map<String, String> trace = tracing.of(span);
        try (KeyValueIterator<String, BookingItinerary> it = index.prefixScan(StateKeys.prefix(impactKey), KEYS)) {
            while (it.hasNext()) {
                KeyValue<String, BookingItinerary> entry = it.next();
                Booking booking = AvroMapping.toDomain(entry.value);
                var impact = service.assess(episode, booking);
                if (impact.isPresent()) {
                    context.forward(ImpactRecords.of(impact.get(), record.timestamp(), trace));
                    published++;
                }
            }
        }
        span.tag("trippulse.impacts", String.valueOf(published));
        if (published > 0) {
            service.assessmentCompleted(episode);
        }
        log.debug("Alert {} ({}) on {}: {} impacts", alert.id(), decision.label(), impactKey, published);
    }

    private void purgeExpiredEpisodes() {
        List<String> expired = new ArrayList<>();
        try (KeyValueIterator<String, EpisodeState> it = episodes.all()) {
            while (it.hasNext()) {
                KeyValue<String, EpisodeState> entry = it.next();
                if (service.isExpired(entry.value.toDomain())) {
                    expired.add(entry.key);
                }
            }
        }
        expired.forEach(episodes::delete);
        if (!expired.isEmpty()) {
            log.debug("Purged {} expired episodes", expired.size());
        }
    }
}
