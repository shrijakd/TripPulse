package com.trippulse.comms.application;

import java.time.Duration;
import java.util.Objects;

/**
 * @param llmTimeout         the most one LLM call may take before the template is used instead
 * @param channel            the customer channel (EMAIL, SMS, PUSH)
 * @param skipNoActionNeeded do not message customers whose booking turned out to be unaffected
 */
public record CommsSettings(Duration llmTimeout, String channel, boolean skipNoActionNeeded) {

    public CommsSettings {
        Objects.requireNonNull(llmTimeout, "llmTimeout");
        if (llmTimeout.isNegative() || llmTimeout.isZero()) {
            throw new IllegalArgumentException("llmTimeout must be positive");
        }
        channel = channel == null ? "EMAIL" : channel;
    }
}
