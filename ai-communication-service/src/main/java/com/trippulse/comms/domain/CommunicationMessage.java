package com.trippulse.comms.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** The message that was stored and published for one outcome. */
public record CommunicationMessage(
        UUID messageId,
        String outcomeId,
        String sagaId,
        String bookingId,
        OutcomeStatus outcomeStatus,
        CustomerMessage customerMessage,
        AgentSummary agentSummary,
        GenerationMode generationMode,
        FallbackReason fallbackReason,
        String model,
        List<String> guardrailViolations,
        Long llmLatencyMs,
        Instant generatedAt) {

    public CommunicationMessage {
        Objects.requireNonNull(messageId, "messageId");
        Objects.requireNonNull(outcomeId, "outcomeId");
        Objects.requireNonNull(customerMessage, "customerMessage");
        Objects.requireNonNull(agentSummary, "agentSummary");
        Objects.requireNonNull(generationMode, "generationMode");
        Objects.requireNonNull(generatedAt, "generatedAt");
        guardrailViolations = guardrailViolations == null ? List.of() : List.copyOf(guardrailViolations);
        if (generationMode == GenerationMode.FALLBACK_TEMPLATE && fallbackReason == null) {
            throw new IllegalArgumentException("a template message must say why the LLM was not used");
        }
    }

    public record CustomerMessage(String channel, String language, String subject, String body) {
    }

    public record AgentSummary(String headline, String summary, List<String> recommendedActions, List<String> riskFlags) {

        public AgentSummary {
            recommendedActions = recommendedActions == null ? List.of() : List.copyOf(recommendedActions);
            riskFlags = riskFlags == null ? List.of() : List.copyOf(riskFlags);
        }
    }
}
