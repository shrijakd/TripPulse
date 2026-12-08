package com.trippulse.orchestrator.adapter.out.metrics;

import com.trippulse.orchestrator.application.port.out.SagaMetrics;
import com.trippulse.orchestrator.domain.OutcomeStatus;
import com.trippulse.orchestrator.domain.SagaStatus;
import com.trippulse.orchestrator.domain.SagaStep;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;
import java.util.Locale;

/**
 * Saga meters. The headline is {@code trippulse.rebooking.decision.latency}: disruption ingested
 * to saga outcome, with an SLO bucket at 2 s, so "p95 under 2 seconds" is one Prometheus query.
 *
 * <p>Histogram buckets, not client-side percentiles: percentiles computed in each instance cannot be
 * combined, buckets from every orchestrator replica add up into one fleet-wide p95.
 */
public final class MicrometerSagaMetrics implements SagaMetrics {

    private final MeterRegistry registry;
    private final Counter started;

    public MicrometerSagaMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.started = Counter.builder("trippulse.saga.started").description("Sagas started").register(registry);
    }

    @Override
    public void started() {
        started.increment();
    }

    @Override
    public void duplicate(String detectedBy) {
        Counter.builder("trippulse.saga.duplicates").description("Impacts ignored because a saga already exists")
                .tag("detected_by", detectedBy).register(registry).increment();
    }

    @Override
    public void step(SagaStep step, String result, Duration duration) {
        Timer.builder("trippulse.saga.step").description("Saga step attempts")
                .tag("step", step.name().toLowerCase(Locale.ROOT)).tag("result", result)
                .publishPercentileHistogram()
                .minimumExpectedValue(Duration.ofMillis(5))
                .maximumExpectedValue(Duration.ofSeconds(30))
                .register(registry).record(duration);
    }

    @Override
    public void finished(OutcomeStatus outcome, Duration decisionLatency) {
        Timer.builder("trippulse.rebooking.decision.latency")
                .description("From disruption ingestion to rebooking outcome")
                .tag("outcome", outcome.name().toLowerCase(Locale.ROOT))
                .publishPercentileHistogram()
                .minimumExpectedValue(Duration.ofMillis(10))
                .maximumExpectedValue(Duration.ofMinutes(2))
                .serviceLevelObjectives(Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(5))
                .register(registry).record(decisionLatency.isNegative() ? Duration.ZERO : decisionLatency);
    }

    @Override
    public void retried(SagaStatus from) {
        Counter.builder("trippulse.saga.retries").description("Finished sagas a person started again")
                .tag("from", from.name().toLowerCase(Locale.ROOT)).register(registry).increment();
    }

    @Override
    public void retryFinished(OutcomeStatus outcome) {
        Counter.builder("trippulse.saga.retry.outcomes").description("Outcomes of retried sagas")
                .tag("outcome", outcome.name().toLowerCase(Locale.ROOT)).register(registry).increment();
    }

    @Override
    public void lockContended() {
        Counter.builder("trippulse.saga.lock.contended").description("Dispatches skipped because another worker held the booking")
                .register(registry).increment();
    }
}
