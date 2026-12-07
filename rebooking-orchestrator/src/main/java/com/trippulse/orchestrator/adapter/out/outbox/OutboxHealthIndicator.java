package com.trippulse.orchestrator.adapter.out.outbox;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;

import java.time.Duration;

/**
 * DOWN when the oldest unpublished event is older than the threshold: sagas are progressing but
 * nobody downstream hears about it (Kafka unreachable, relay stuck). Not part of readiness: the
 * service can still accept impacts, the events wait in the outbox.
 */
public final class OutboxHealthIndicator implements HealthIndicator {

    private final OutboxRelay relay;
    private final Duration threshold;

    public OutboxHealthIndicator(OutboxRelay relay, Duration threshold) {
        this.relay = relay;
        this.threshold = threshold;
    }

    @Override
    public Health health() {
        Duration lag = relay.oldestPendingAge().orElse(Duration.ZERO);
        Health.Builder builder = lag.compareTo(threshold) > 0 ? Health.down() : Health.up();
        return builder.withDetail("oldestUnpublished", lag.toString()).withDetail("threshold", threshold.toString()).build();
    }
}
