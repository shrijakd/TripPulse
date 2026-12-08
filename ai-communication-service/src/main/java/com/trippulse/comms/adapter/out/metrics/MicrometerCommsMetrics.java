package com.trippulse.comms.adapter.out.metrics;

import com.trippulse.comms.application.port.out.CommsMetrics;
import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.comms.domain.GuardrailRule;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import java.time.Duration;

/**
 * trippulse.comms.llm.latency{outcome}            how long the LLM takes, and how often it fails
 * trippulse.comms.generated{mode,status,reason}   LLM vs template, per outcome status
 * trippulse.comms.guardrail.violations{rule}      which guardrails the model breaks: prompt work to do
 * trippulse.comms.duplicates / .skipped{reason}
 */
public class MicrometerCommsMetrics implements CommsMetrics {

    private final MeterRegistry registry;

    public MicrometerCommsMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void llmCall(String outcome, Duration latency) {
        Timer.builder("trippulse.comms.llm.latency")
                .description("LLM call duration by outcome")
                .tag("outcome", outcome)
                .publishPercentileHistogram()      // buckets add up across replicas; percentiles do not
                .minimumExpectedValue(Duration.ofMillis(50))
                .maximumExpectedValue(Duration.ofSeconds(60))
                .register(registry)
                .record(latency);
    }

    @Override
    public void guardrailViolation(GuardrailRule rule) {
        Counter.builder("trippulse.comms.guardrail.violations").tag("rule", rule.name()).register(registry).increment();
    }

    @Override
    public void generated(CommunicationMessage m) {
        Counter.builder("trippulse.comms.generated")
                .tag("mode", m.generationMode().name())
                .tag("status", m.outcomeStatus().name())
                .tag("reason", m.fallbackReason() == null ? "none" : m.fallbackReason().name())
                .register(registry)
                .increment();
    }

    @Override
    public void duplicateOutcome() {
        registry.counter("trippulse.comms.duplicates").increment();
    }

    @Override
    public void skipped(String reason) {
        registry.counter("trippulse.comms.skipped", "reason", reason).increment();
    }
}
