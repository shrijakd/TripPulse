package com.trippulse.comms.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * trippulse.comms.* settings.
 *
 * @param listenerConcurrency consumer threads for rebooking.outcomes (12 partitions)
 * @param channel             customer channel stamped on every message
 * @param skipNoActionNeeded  send nothing when the saga found nothing to change
 * @param sendTimeout         how long to wait for the broker to acknowledge a message
 */
@ConfigurationProperties("trippulse.comms")
public record CommsProperties(
        @DefaultValue("6") int listenerConcurrency,
        @DefaultValue("EMAIL") String channel,
        @DefaultValue("true") boolean skipNoActionNeeded,
        @DefaultValue("10s") Duration sendTimeout,
        @DefaultValue Llm llm) {

    /**
     * @param timeout            hard budget for one LLM call, after which the template is sent
     * @param samplingParameters send temperature/top_p/top_k to Anthropic. Off by default: Claude
     *                           Opus 5.5 and other current models reject them with HTTP 400, and
     *                           Spring AI 1.1 sends temperature 0.8 unless told otherwise
     * @param breaker            when to stop calling a failing provider for a while
     */
    public record Llm(
            @DefaultValue("30s") Duration timeout,
            @DefaultValue("false") boolean samplingParameters,
            @DefaultValue Breaker breaker) {
    }

    /**
     * @param failureRateThreshold percent of failed calls in the window that opens the breaker
     * @param slidingWindowSize    calls the failure rate is computed over
     * @param minimumNumberOfCalls calls needed before the rate is judged at all
     * @param waitInOpenState      how long to skip the LLM before trying it again
     */
    public record Breaker(
            @DefaultValue("50") float failureRateThreshold,
            @DefaultValue("20") int slidingWindowSize,
            @DefaultValue("5") int minimumNumberOfCalls,
            @DefaultValue("30s") Duration waitInOpenState) {
    }
}
