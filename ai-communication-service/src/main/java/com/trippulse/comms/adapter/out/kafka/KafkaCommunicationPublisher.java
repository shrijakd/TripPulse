package com.trippulse.comms.adapter.out.kafka;

import com.trippulse.avro.comms.CommunicationGenerated;
import com.trippulse.comms.application.port.out.CommunicationPublisher;
import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Publishes to comms.generated, keyed by bookingId so one customer's messages stay in order, and
 * waits for the acknowledgement: the consumer offset must not move past an outcome whose message
 * did not reach the broker.
 *
 * <p>Delivery is at least once. A crash between the send and the offset commit sends the same
 * stored message again with the same messageId, which is what consumers de-duplicate on.
 */
public class KafkaCommunicationPublisher implements CommunicationPublisher {

    private static final byte[] SOURCE = "ai-communication-service".getBytes(StandardCharsets.UTF_8);

    private final KafkaTemplate<String, CommunicationGenerated> template;
    private final Duration sendTimeout;

    public KafkaCommunicationPublisher(KafkaTemplate<String, CommunicationGenerated> template, Duration sendTimeout) {
        this.template = template;
        this.sendTimeout = sendTimeout;
    }

    @Override
    public void publish(CommunicationMessage message) {
        ProducerRecord<String, CommunicationGenerated> record = new ProducerRecord<>(
                Topics.COMMS_GENERATED, message.bookingId(), AvroCommunicationMapper.toAvro(message));
        record.headers().add(TripPulseHeaders.IDEMPOTENCY_KEY, message.messageId().toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add(TripPulseHeaders.SOURCE_SERVICE, SOURCE);
        try {
            template.send(record).get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while publishing " + message.messageId(), e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("could not publish message " + message.messageId(), e);
        }
    }
}
