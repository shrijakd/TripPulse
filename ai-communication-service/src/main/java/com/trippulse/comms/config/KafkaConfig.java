package com.trippulse.comms.config;

import com.trippulse.avro.comms.CommunicationGenerated;
import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import org.apache.avro.specific.SpecificRecordBase;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Producer for comms.generated and the consumer's error handling.
 *
 * <p>A failing record is retried 3 times with exponential backoff (a database or broker blip), then
 * dead-lettered to rebooking.outcomes.DLT with a {@code tp-dlt-reason} header. A record that cannot
 * be deserialised or mapped is dead-lettered at once. An LLM failure never reaches this handler:
 * the service answers it with the template.
 */
@Configuration(proxyBeanMethods = false)
class KafkaConfig {

    @Bean
    KafkaTemplate<String, CommunicationGenerated> commsKafkaTemplate(KafkaProperties kafka) {
        return new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(kafka.buildProducerProperties(null)));
    }

    @Bean
    CommonErrorHandler kafkaErrorHandler(KafkaProperties kafka) {
        Map<String, Object> avro = new LinkedHashMap<>(kafka.buildProducerProperties(null));
        KafkaOperations<Object, Object> avroTemplate = new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(avro));
        Map<String, Object> bytes = new LinkedHashMap<>(avro);
        bytes.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class);
        KafkaOperations<Object, Object> rawTemplate = new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(bytes));

        Map<Class<?>, KafkaOperations<?, ?>> templates = new LinkedHashMap<>();
        templates.put(byte[].class, rawTemplate);              // undeserialisable: original bytes
        templates.put(SpecificRecordBase.class, avroTemplate); // valid Avro that failed processing

        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(templates,
                (record, ex) -> new TopicPartition(Topics.deadLetterOf(record.topic()), -1));
        recoverer.setHeadersFunction((record, ex) -> {
            Throwable root = ex;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            String reason = root.getClass().getSimpleName() + ": " + root.getMessage();
            return new RecordHeaders(new RecordHeader[]{
                    new RecordHeader(TripPulseHeaders.DLT_REASON, reason.getBytes(StandardCharsets.UTF_8))});
        });

        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(3);
        backOff.setInitialInterval(200);
        backOff.setMultiplier(2.0);
        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(IllegalArgumentException.class, NullPointerException.class);
        return handler;
    }
}
