package com.trippulse.ingestion.adapter.out.metrics;

import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.ingestion.application.IngestionResult;
import com.trippulse.ingestion.application.port.out.IngestionMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/** Exposed in Prometheus as trippulse_ingestion_events_total{source,outcome}. */
public class MicrometerIngestionMetrics implements IngestionMetrics {

    private final MeterRegistry registry;

    public MicrometerIngestionMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void recordOutcome(DisruptionSource source, IngestionResult.Outcome outcome) {
        counter(source, outcome.name()).increment();
    }

    @Override
    public void recordPublishFailure(DisruptionSource source) {
        counter(source, "PUBLISH_FAILED").increment();
    }

    private Counter counter(DisruptionSource source, String outcome) {
        return Counter.builder("trippulse.ingestion.events")
                .description("Feed messages processed by outcome")
                .tag("source", source.name())
                .tag("outcome", outcome)
                .register(registry);
    }
}
