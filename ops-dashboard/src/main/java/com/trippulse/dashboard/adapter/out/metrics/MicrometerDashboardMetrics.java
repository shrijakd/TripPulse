package com.trippulse.dashboard.adapter.out.metrics;

import com.trippulse.dashboard.application.OpsProjection;
import com.trippulse.dashboard.application.port.out.DashboardMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * {@code trippulse.dashboard.*} meters: events applied (and whether they changed the view), delta
 * sizes, sign-ins by result, overrides by action and answer.
 */
public final class MicrometerDashboardMetrics implements DashboardMetrics {

    private final MeterRegistry registry;
    private final DistributionSummary deltaSize;

    public MicrometerDashboardMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.deltaSize = DistributionSummary.builder("trippulse.dashboard.delta.entities")
                .description("Entities per delta sent to browsers")
                .register(registry);
    }

    /** Separate from the constructor: the projection needs the metrics before it exists. */
    public void watch(OpsProjection projection) {
        Gauge.builder("trippulse.dashboard.view.entities", projection, OpsProjection::size)
                .description("Disruptions, bookings and sagas held in memory")
                .register(registry);
        Gauge.builder("trippulse.dashboard.view.version", projection, OpsProjection::version)
                .description("Version of the live view")
                .register(registry);
    }

    @Override
    public void eventApplied(String kind, boolean changedTheView) {
        Counter.builder("trippulse.dashboard.events")
                .tag("kind", kind)
                .tag("changed", Boolean.toString(changedTheView))
                .register(registry)
                .increment();
    }

    @Override
    public void deltaPublished(int entities) {
        deltaSize.record(entities);
    }

    @Override
    public void login(String result) {
        Counter.builder("trippulse.dashboard.logins").tag("result", result).register(registry).increment();
    }

    @Override
    public void override(String action, int status) {
        Counter.builder("trippulse.dashboard.overrides")
                .tag("action", action)
                .tag("status", Integer.toString(status))
                .register(registry)
                .increment();
    }
}
