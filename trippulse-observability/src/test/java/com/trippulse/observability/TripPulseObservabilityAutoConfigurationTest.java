package com.trippulse.observability;

import com.trippulse.observability.test.TestTracing;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TripPulseObservabilityAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TripPulseObservabilityAutoConfiguration.class));

    @Test
    void withoutATracerTheCarrierIsTheNoopOne() {
        runner.run(context -> assertThat(context.getBean(TraceHeaders.class)).isSameAs(TraceHeaders.noop()));
    }

    @Test
    void withATracerTheCarrierWritesRealHeaders() {
        try (TestTracing tracing = new TestTracing()) {
            runner.withBean(Tracer.class, tracing::tracer)
                    .withBean(Propagator.class, tracing::propagator)
                    .run(context -> {
                        TraceHeaders headers = context.getBean(TraceHeaders.class);
                        assertThat(headers).isNotSameAs(TraceHeaders.noop());
                        assertThat(headers.fields()).contains("traceparent");
                    });
        }
    }

    @Test
    void everyTemplateAndRecordListenerIsObservedButBatchListenersAreNot() {
        runner.withBean("template", KafkaTemplate.class,
                        () -> new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(Map.<String, Object>of())))
                .withBean("records", ConcurrentKafkaListenerContainerFactory.class, ConcurrentKafkaListenerContainerFactory::new)
                .withBean("batches", ConcurrentKafkaListenerContainerFactory.class, () -> {
                    ConcurrentKafkaListenerContainerFactory<Object, Object> f = new ConcurrentKafkaListenerContainerFactory<>();
                    f.setBatchListener(true);
                    return f;
                })
                .run(context -> {
                    assertThat(context.getBean("template", KafkaTemplate.class))
                            .extracting("observationEnabled").isEqualTo(true);
                    assertThat(context.getBean("records", ConcurrentKafkaListenerContainerFactory.class)
                            .getContainerProperties().isObservationEnabled()).isTrue();
                    assertThat(context.getBean("batches", ConcurrentKafkaListenerContainerFactory.class)
                            .getContainerProperties().isObservationEnabled()).isFalse();
                });
    }

    @Test
    void theKafkaSwitchCanBeTurnedOff() {
        runner.withPropertyValues("trippulse.observability.kafka.enabled=false")
                .withBean("template", KafkaTemplate.class,
                        () -> new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(Map.<String, Object>of())))
                .run(context -> assertThat(context.getBean("template", KafkaTemplate.class))
                        .extracting("observationEnabled").isEqualTo(false));
    }

    @Test
    void scheduledTaskRunsAreNotObservedByDefault() {
        runner.run(context -> {
            ObservationPredicate predicate = context.getBean(ObservationPredicate.class);
            assertThat(predicate.test("tasks.scheduled.execution", new Observation.Context())).isFalse();
            assertThat(predicate.test("spring.kafka.template", new Observation.Context())).isTrue();
            assertThat(predicate.test("http.server.requests", new Observation.Context())).isTrue();
        });
    }

    @Test
    void scheduledTaskObservationCanBeSwitchedBackOn() {
        runner.withPropertyValues("trippulse.observability.scheduled-tasks.enabled=true")
                .run(context -> assertThat(context).doesNotHaveBean(ObservationPredicate.class));
    }

    @Test
    void latencyHistogramsAreRegisteredAsAMeterFilter() {
        runner.run(context -> assertThat(context).hasSingleBean(LatencyHistograms.class));
    }
}
