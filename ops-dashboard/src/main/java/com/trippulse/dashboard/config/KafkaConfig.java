package com.trippulse.dashboard.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties.AckMode;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/**
 * A batch listener that never commits (see OpsEventListener). Errors are logged and the batch moves
 * on: the dashboard only displays data, and the services that own it handle their own failures.
 */
@Configuration(proxyBeanMethods = false)
class KafkaConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaConfig.class);

    @Bean
    ConcurrentKafkaListenerContainerFactory<String, Object> opsListenerFactory(ConsumerFactory<String, Object> consumers) {
        ConcurrentKafkaListenerContainerFactory<String, Object> factory = new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumers);
        factory.setBatchListener(true);
        // MANUAL and never acknowledged: offsets are never committed, every start replays.
        factory.getContainerProperties().setAckMode(AckMode.MANUAL);
        factory.setCommonErrorHandler(new DefaultErrorHandler(
                (record, e) -> log.warn("Skipping {}-{}@{}: {}", record.topic(), record.partition(), record.offset(),
                        e.toString()),
                new FixedBackOff(0L, 0L)));
        return factory;
    }
}
