package com.trippulse.impact.adapter.metrics;

import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.impact.SeverityBand;
import com.trippulse.impact.application.port.out.ImpactMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

/**
 * Micrometer implementation. The latency timer publishes a histogram so Prometheus can compute
 * the p95 the SLO is defined on, plus an SLO bucket at exactly 2 s.
 */
public final class MicrometerImpactMetrics implements ImpactMetrics {

    private final MeterRegistry registry;
    private final Timer latency;

    public MicrometerImpactMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.latency = Timer.builder("trippulse.impact.assessment.latency")
                .description("Alert ingestion to completed impact assessment")
                .publishPercentileHistogram()
                .serviceLevelObjectives(Duration.ofSeconds(2))
                .register(registry);
    }

    @Override
    public void alert(DisruptionType type, String decision) {
        registry.counter("trippulse.impact.alerts", "type", type.name(), "decision", decision).increment();
    }

    @Override
    public void impact(SeverityBand band) {
        registry.counter("trippulse.impact.impacts", "band", band.name()).increment();
    }

    @Override
    public void assessmentLatency(Duration duration) {
        latency.record(duration.isNegative() ? Duration.ZERO : duration);
    }

    @Override
    public void booking(String outcome) {
        registry.counter("trippulse.impact.bookings", "outcome", outcome).increment();
    }

    @Override
    public void rejected(String topic, String reason) {
        registry.counter("trippulse.impact.rejected", "topic", topic, "reason", reason).increment();
    }
}
