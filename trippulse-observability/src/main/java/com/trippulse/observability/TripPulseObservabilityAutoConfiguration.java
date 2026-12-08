package com.trippulse.observability;

import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.observation.ObservationPredicate;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Observability defaults for every TripPulse service. Spring Boot does the heavy lifting (Micrometer
 * Tracing with the OpenTelemetry bridge, the OTLP exporter, trace ids in log lines, exemplars on
 * Prometheus histograms); this adds what Boot leaves to the application.
 *
 * <p>Export is configured per environment, not here: {@code management.otlp.tracing.endpoint} and
 * {@code management.tracing.sampling.probability}. With no endpoint, spans are still created (trace
 * ids still appear in logs and on Kafka records) but go nowhere.
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.actuate.autoconfigure.tracing.MicrometerTracingAutoConfiguration",
        "org.springframework.boot.actuate.autoconfigure.tracing.OpenTelemetryTracingAutoConfiguration"})
public class TripPulseObservabilityAutoConfiguration {

    /** A real carrier when a tracer is configured, a no-op one otherwise (tests, tracing off). */
    @Bean
    @ConditionalOnMissingBean
    TraceHeaders traceHeaders(ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        Tracer t = tracer.getIfUnique();
        Propagator p = propagator.getIfUnique();
        return t == null || p == null ? TraceHeaders.noop() : new TraceHeaders(t, p);
    }

    @Bean
    MeterFilter tripPulseLatencyHistograms() {
        return new LatencyHistograms();
    }

    /**
     * Spring observes every {@code @Scheduled} run. The outbox relay polls several times a second, so
     * each service would send a stream of one-span traces that bury the real ones (over a thousand
     * in five minutes on the demo stack). Work a job does for an event is traced anyway: the relay
     * continues the trace stored with each outbox row.
     */
    @Bean
    @ConditionalOnProperty(prefix = "trippulse.observability.scheduled-tasks", name = "enabled", havingValue = "false",
            matchIfMissing = true)
    ObservationPredicate tripPulseSkipScheduledTasks() {
        return (name, context) -> !SCHEDULED_TASK_OBSERVATION.equals(name);
    }

    static final String SCHEDULED_TASK_OBSERVATION = "tasks.scheduled.execution";

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.kafka.core.KafkaTemplate")
    @ConditionalOnProperty(prefix = "trippulse.observability.kafka", name = "enabled", matchIfMissing = true)
    static class KafkaObservation {

        /** Static: a post-processor must exist before the beans it post-processes. */
        @Bean
        static KafkaObservationPostProcessor tripPulseKafkaObservation() {
            return new KafkaObservationPostProcessor();
        }
    }
}
