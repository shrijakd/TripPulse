package com.trippulse.observability;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;

import java.time.Duration;
import java.util.Set;

/**
 * Publishes histogram buckets for the latency timers the dashboards and alerts read, so that
 * "p95 over all instances" is one {@code histogram_quantile} in Prometheus. Client-side percentiles
 * cannot be added up across instances; buckets can.
 *
 * <p>Bounded between 5 ms and 30 s: Micrometer then publishes about 60 buckets per series, which is
 * cheap and still accurate to roughly 10 % at any quantile.
 */
public final class LatencyHistograms implements MeterFilter {

    /** HTTP server, HTTP client, Kafka send and Kafka listener timers. */
    public static final Set<String> TIMERS = Set.of(
            "http.server.requests", "http.client.requests", "spring.kafka.template", "spring.kafka.listener");

    static final Duration MIN = Duration.ofMillis(5);
    static final Duration MAX = Duration.ofSeconds(30);

    @Override
    public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
        if (!TIMERS.contains(id.getName())) {
            return config;
        }
        return DistributionStatisticConfig.builder()
                .percentilesHistogram(true)
                .minimumExpectedValue((double) MIN.toNanos())
                .maximumExpectedValue((double) MAX.toNanos())
                .build()
                .merge(config);
    }
}
