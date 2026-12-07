package com.trippulse.comms.application.port.out;

import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.comms.domain.GuardrailRule;

import java.time.Duration;

/** What the service reports about itself. */
public interface CommsMetrics {

    /** outcome: success, timeout, error, unparseable. */
    void llmCall(String outcome, Duration latency);

    void guardrailViolation(GuardrailRule rule);

    void generated(CommunicationMessage message);

    void duplicateOutcome();

    void skipped(String reason);

    CommsMetrics NOOP = new CommsMetrics() {
        @Override
        public void llmCall(String outcome, Duration latency) {
        }

        @Override
        public void guardrailViolation(GuardrailRule rule) {
        }

        @Override
        public void generated(CommunicationMessage message) {
        }

        @Override
        public void duplicateOutcome() {
        }

        @Override
        public void skipped(String reason) {
        }
    };
}
