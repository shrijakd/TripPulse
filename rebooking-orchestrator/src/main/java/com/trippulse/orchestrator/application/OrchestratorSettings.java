package com.trippulse.orchestrator.application;

import java.time.Duration;

/**
 * Tuning of the saga engine.
 *
 * @param maxStepAttempts         attempts per forward step before compensating
 * @param maxCompensationAttempts attempts to release holds before asking a person
 * @param initialBackoff          first retry delay; doubles per attempt
 * @param maxBackoff              cap on any retry delay (also caps a supplier's Retry-After)
 * @param maxAutoChanges          more changed items than this needs an agent's approval
 * @param alternativesLimit       offers requested per item
 */
public record OrchestratorSettings(int maxStepAttempts, int maxCompensationAttempts, Duration initialBackoff,
                                   Duration maxBackoff, int maxAutoChanges, int alternativesLimit) {

    public OrchestratorSettings {
        if (maxStepAttempts < 1 || maxCompensationAttempts < 1) {
            throw new IllegalArgumentException("attempts must be at least 1");
        }
        if (initialBackoff.isNegative() || maxBackoff.compareTo(initialBackoff) < 0) {
            throw new IllegalArgumentException("backoff must satisfy 0 <= initial <= max");
        }
    }

    /** initial * 2^(attempt-1), at least the supplier's Retry-After, never more than the cap. */
    public Duration backoff(int attempt, Duration retryAfter) {
        long factor = 1L << Math.min(20, Math.max(0, attempt - 1));
        Duration exponential = initialBackoff.multipliedBy(factor);
        Duration wanted = retryAfter != null && retryAfter.compareTo(exponential) > 0 ? retryAfter : exponential;
        return wanted.compareTo(maxBackoff) > 0 ? maxBackoff : wanted;
    }
}
