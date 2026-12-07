package com.trippulse.impact.adapter.streams;

import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import io.micrometer.core.instrument.Metrics;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.errors.DeserializationExceptionHandler;
import org.apache.kafka.streams.errors.ErrorHandlerContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Records that cannot even be deserialised (wrong schema id, corrupted bytes) on
 * {@code disruptions.raw} are copied, byte for byte, to {@code disruptions.raw.DLT} with the reason
 * and their origin in headers, and skipped. On any other topic they are logged and skipped.
 *
 * <p>Failing the whole application on one bad record (the Kafka Streams default) would stop
 * disruption handling for every customer until someone deletes the record by hand.
 *
 * <p>Trade-off: this write uses its own non-transactional producer, so after a crash a poison
 * record can be dead-lettered twice. The DLT headers carry the original topic, partition and
 * offset, which makes such duplicates obvious.
 */
public class DeadLetterDeserializationHandler implements DeserializationExceptionHandler {

    public static final String ORIGINAL_TOPIC = "tp-dlt-original-topic";
    public static final String ORIGINAL_PARTITION = "tp-dlt-original-partition";
    public static final String ORIGINAL_OFFSET = "tp-dlt-original-offset";

    private static final Logger log = LoggerFactory.getLogger(DeadLetterDeserializationHandler.class);

    private Producer<byte[], byte[]> producer;

    public DeadLetterDeserializationHandler() {
    }

    DeadLetterDeserializationHandler(Producer<byte[], byte[]> producer) {
        this.producer = producer;
    }

    @Override
    public void configure(Map<String, ?> configs) {
        if (producer != null) {
            return;
        }
        Map<String, Object> props = new HashMap<>();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, configs.get(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG));
        props.put(ProducerConfig.CLIENT_ID_CONFIG, configs.get(StreamsConfig.APPLICATION_ID_CONFIG) + "-dlt");
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        producer = new KafkaProducer<>(props, new ByteArraySerializer(), new ByteArraySerializer());
    }

    @Override
    public DeserializationHandlerResponse handle(ErrorHandlerContext context, ConsumerRecord<byte[], byte[]> record,
                                                 Exception exception) {
        String reason = exception.getClass().getSimpleName() + ": " + exception.getMessage();
        Metrics.counter("trippulse.impact.rejected", "topic", record.topic(), "reason", "undeserializable").increment();

        if (!Topics.DISRUPTIONS_RAW.equals(record.topic())) {
            log.error("Skipping undeserialisable record {}-{}@{}: {}", record.topic(), record.partition(),
                    record.offset(), reason);
            return DeserializationHandlerResponse.CONTINUE;
        }
        RecordHeaders headers = new RecordHeaders(record.headers().toArray());
        headers.add(TripPulseHeaders.DLT_REASON, utf8(reason));
        headers.add(ORIGINAL_TOPIC, utf8(record.topic()));
        headers.add(ORIGINAL_PARTITION, utf8(Integer.toString(record.partition())));
        headers.add(ORIGINAL_OFFSET, utf8(Long.toString(record.offset())));
        try {
            producer.send(new ProducerRecord<>(Topics.DISRUPTIONS_RAW_DLT, null, record.key(), record.value(), headers))
                    .get(10, TimeUnit.SECONDS);
            log.warn("Dead-lettered undeserialisable record {}-{}@{}: {}", record.topic(), record.partition(),
                    record.offset(), reason);
            return DeserializationHandlerResponse.CONTINUE;
        } catch (Exception e) {
            // Do not lose the record silently: stop, so it is retried after the restart.
            log.error("Could not dead-letter {}-{}@{}", record.topic(), record.partition(), record.offset(), e);
            return DeserializationHandlerResponse.FAIL;
        }
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
