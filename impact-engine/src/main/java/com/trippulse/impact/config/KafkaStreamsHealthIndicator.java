package com.trippulse.impact.config;

import org.apache.kafka.streams.KafkaStreams;
import org.springframework.boot.actuate.health.AbstractHealthIndicator;
import org.springframework.boot.actuate.health.Health;
import org.springframework.kafka.config.StreamsBuilderFactoryBean;

/**
 * UP while Kafka Streams is RUNNING or REBALANCING (a rebalance is normal operation).
 * DOWN once it is in ERROR or shut down, so Kubernetes restarts the pod; OUT_OF_SERVICE
 * while it is still starting, so readiness holds traffic back.
 */
public class KafkaStreamsHealthIndicator extends AbstractHealthIndicator {

    private final StreamsBuilderFactoryBean factory;

    public KafkaStreamsHealthIndicator(StreamsBuilderFactoryBean factory) {
        super("Kafka Streams health check failed");
        this.factory = factory;
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) {
        KafkaStreams streams = factory.getKafkaStreams();
        if (streams == null) {
            builder.outOfService().withDetail("state", "NOT_STARTED");
            return;
        }
        KafkaStreams.State state = streams.state();
        switch (state) {
            case RUNNING, REBALANCING -> builder.up();
            case CREATED -> builder.outOfService();
            default -> builder.down();
        }
        builder.withDetail("state", state.name())
                .withDetail("threads", streams.metadataForLocalThreads().size());
    }
}
