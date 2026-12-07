package com.trippulse.comms.application.port.in;

/** Which LLM is behind the service and whether it is currently being used. */
public interface LlmStatusQuery {

    LlmStatus llmStatus();

    /**
     * @param provider     "anthropic/claude-opus-5-5", or "none"
     * @param breakerState CLOSED, OPEN, HALF_OPEN ...: OPEN means every message uses the template
     */
    record LlmStatus(String provider, boolean enabled, String breakerState, float failureRatePercent,
                     long timeoutMs) {
    }
}
