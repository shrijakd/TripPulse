package com.trippulse.orchestrator.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Everything tunable about the orchestrator. Defaults suit the local stack.
 *
 * @param maxAutoChanges     more changed items than this in one saga needs an agent's approval
 * @param candidatesPerItem  alternatives remembered per item, tried in order if one sells out
 * @param searchHorizon      how far after the traveller is available again we look for slots
 * @param maxConcurrentSagas booking drains running at once on this instance
 * @param lockTtl            Redis booking lock lifetime (bounds how long a crashed worker blocks)
 * @param idempotencyTtl     how long Redis remembers processed impact ids
 * @param recoveryInterval   how often due sagas (retries, orphans) are re-dispatched
 */
@ConfigurationProperties("trippulse.orchestrator")
public record OrchestratorProperties(
        @DefaultValue("3") int maxStepAttempts,
        @DefaultValue("5") int maxCompensationAttempts,
        @DefaultValue("250ms") Duration initialBackoff,
        @DefaultValue("5s") Duration maxBackoff,
        @DefaultValue("3") int maxAutoChanges,
        @DefaultValue("10") int alternativesLimit,
        @DefaultValue("3") int candidatesPerItem,
        @DefaultValue("24h") Duration searchHorizon,
        @DefaultValue("32") int maxConcurrentSagas,
        @DefaultValue("60s") Duration lockTtl,
        @DefaultValue("7d") Duration idempotencyTtl,
        @DefaultValue("500ms") Duration recoveryInterval,
        @DefaultValue("200") int recoveryBatch,
        @DefaultValue Supplier supplier,
        @DefaultValue Outbox outbox) {

    /** The supplier-adapters service. */
    public record Supplier(@DefaultValue("http://localhost:18104") String baseUrl,
                           @DefaultValue("1s") Duration connectTimeout,
                           @DefaultValue("5s") Duration readTimeout) {
    }

    /**
     * @param healthLagThreshold outbox health turns DOWN when the oldest unpublished event is older
     */
    public record Outbox(@DefaultValue("100ms") Duration pollInterval,
                         @DefaultValue("200") int batchSize,
                         @DefaultValue("10s") Duration sendTimeout,
                         @DefaultValue("24h") Duration retention,
                         @DefaultValue("60s") Duration healthLagThreshold) {
    }
}
