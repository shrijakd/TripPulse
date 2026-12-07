package com.trippulse.comms.domain;

import java.util.Objects;

/** One broken guardrail, with the offending text so an agent can see why the LLM draft was dropped. */
public record Violation(GuardrailRule rule, String field, String detail) {

    public Violation {
        Objects.requireNonNull(rule, "rule");
        Objects.requireNonNull(field, "field");
        detail = detail == null ? "" : detail;
    }

    /** "NUMBER_NOT_IN_FACTS customerBody: 49". The form stored and published. */
    @Override
    public String toString() {
        return rule + " " + field + (detail.isEmpty() ? "" : ": " + detail);
    }
}
