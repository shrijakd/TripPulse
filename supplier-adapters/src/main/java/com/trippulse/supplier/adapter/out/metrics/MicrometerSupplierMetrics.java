package com.trippulse.supplier.adapter.out.metrics;

import com.trippulse.supplier.application.port.out.SupplierMetrics;
import com.trippulse.supplier.domain.SupplierType;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

/**
 * {@code trippulse.supplier.calls{type, operation, outcome}}: a timer, so one meter gives call
 * counts, error ratios and latency percentiles. Resilience4j publishes its own breaker, retry and
 * bulkhead meters next to it ({@code resilience4j_circuitbreaker_state} ...).
 */
public final class MicrometerSupplierMetrics implements SupplierMetrics {

    private final MeterRegistry registry;

    public MicrometerSupplierMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void call(SupplierType type, String operation, String outcome, Duration duration) {
        Timer.builder("trippulse.supplier.calls")
                .description("Calls to supplier systems through the adapter layer")
                .tag("type", type.key())
                .tag("operation", operation)
                .tag("outcome", outcome)
                .publishPercentiles(0.5, 0.95, 0.99)
                .register(registry)
                .record(duration);
    }
}
