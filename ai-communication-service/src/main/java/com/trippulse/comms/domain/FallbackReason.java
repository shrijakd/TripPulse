package com.trippulse.comms.domain;

/** Why a message was written from the template instead of by the LLM. */
public enum FallbackReason {
    /** No LLM provider configured (spring.ai.model.chat=none). */
    LLM_DISABLED,
    /** The circuit breaker is open after recent failures: the LLM was not called. */
    CIRCUIT_OPEN,
    /** The LLM did not answer within the time budget. */
    TIMEOUT,
    /** The provider returned an error (HTTP 4xx/5xx, connection failure). */
    LLM_ERROR,
    /** The LLM answered, but not with the JSON we asked for (or it refused). */
    UNPARSEABLE_OUTPUT,
    /** The LLM answered, but its draft broke at least one guardrail. */
    GUARDRAIL_VIOLATION
}
