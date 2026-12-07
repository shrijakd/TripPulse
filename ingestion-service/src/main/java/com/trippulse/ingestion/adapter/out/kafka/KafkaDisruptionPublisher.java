package com.trippulse.ingestion.adapter.out.kafka;

import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import com.trippulse.ingestion.application.PublishFailedException;
import com.trippulse.ingestion.application.port.out.DisruptionPublisher;
import com.trippulse.ingestion.domain.normalize.NormalizedDisruption;
import org.apache.avro.specific.SpecificRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Writes to disruptions.raw, keyed by impact key.
 *
 * <p>Keying by impact key (not eventId) keeps every alert about the same flight, airport or
 * supplier on one partition, in order. The impact engine relies on that ordering to de-duplicate
 * repeated alerts inside a time window.
 *
 * <p>The send blocks until the broker acknowledges with acks=all on an idempotent producer. The
 * HTTP caller only gets "accepted" once the event is durable.
 */
public class KafkaDisruptionPublisher implements DisruptionPublisher {

    static final String SERVICE_NAME = "ingestion-service";

    private final KafkaTemplate<String, SpecificRecord> kafka;
    private final Duration timeout;

    public KafkaDisruptionPublisher(KafkaTemplate<String, SpecificRecord> kafka, Duration timeout) {
        this.kafka = kafka;
        this.timeout = timeout;
    }

    @Override
    public void publish(NormalizedDisruption normalized, Instant ingestedAt) {
        DisruptionEvent event = DisruptionAvroMapper.toAvro(normalized, ingestedAt);
        ProducerRecord<String, SpecificRecord> record =
                new ProducerRecord<>(Topics.DISRUPTIONS_RAW, event.getScope().getKey(), event);
        byte[] eventId = event.getEventId().getBytes(StandardCharsets.UTF_8);
        record.headers()
                .add(TripPulseHeaders.IDEMPOTENCY_KEY, eventId)
                .add(TripPulseHeaders.CORRELATION_ID, eventId)
                .add(TripPulseHeaders.SOURCE_SERVICE, SERVICE_NAME.getBytes(StandardCharsets.UTF_8));
        try {
            kafka.send(record).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PublishFailedException("interrupted while publishing " + event.getEventId(), e);
        } catch (ExecutionException | TimeoutException e) {
            throw new PublishFailedException("broker did not acknowledge " + event.getEventId(), e);
        }
    }
}
