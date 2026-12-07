package com.trippulse.ingestion.domain.normalize;

import com.trippulse.domain.shared.DisruptionId;

/**
 * Either a disruption worth publishing, or a well-formed message that needs no action (an on-time
 * flight, a minor weather note). Malformed messages never get here: they fail on construction.
 */
public sealed interface NormalizationResult {

    DisruptionId eventId();

    record Accepted(NormalizedDisruption normalized) implements NormalizationResult {
        @Override
        public DisruptionId eventId() {
            return normalized.disruption().id();
        }
    }

    record Ignored(DisruptionId eventId, String reason) implements NormalizationResult {
    }
}
