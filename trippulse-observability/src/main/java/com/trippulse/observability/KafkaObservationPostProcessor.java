package com.trippulse.observability;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.kafka.config.AbstractKafkaListenerContainerFactory;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Switches Spring Kafka's observation on for every {@link KafkaTemplate} and every per-record
 * listener container factory, including the ones a service builds itself (Spring Boot's
 * {@code spring.kafka.*.observation-enabled} only reaches the beans Boot creates).
 *
 * <p>An observed send writes {@code traceparent} onto the record; an observed listener continues that
 * trace. Batch listeners are left alone on purpose: the ops dashboard reads every topic into its
 * view, and a span per record there would hang a dashboard span off every trace in the system.
 */
public final class KafkaObservationPostProcessor implements BeanPostProcessor {

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof KafkaTemplate<?, ?> template) {
            template.setObservationEnabled(true);
        } else if (bean instanceof AbstractKafkaListenerContainerFactory<?, ?, ?> factory
                && !Boolean.TRUE.equals(factory.isBatchListener())) {
            factory.getContainerProperties().setObservationEnabled(true);
        }
        return bean;
    }
}
