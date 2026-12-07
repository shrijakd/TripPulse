package com.trippulse.comms.domain;

import java.util.List;

/**
 * The words of a message, before it is checked: what the LLM writes, or what a template renders.
 * Risk flags are not part of it: code derives those from the facts (see {@link RiskFlags}).
 */
public record Draft(
        String customerSubject,
        String customerBody,
        String agentHeadline,
        String agentSummary,
        List<String> recommendedActions) {

    public Draft {
        customerSubject = clean(customerSubject);
        customerBody = clean(customerBody);
        agentHeadline = clean(agentHeadline);
        agentSummary = clean(agentSummary);
        recommendedActions = recommendedActions == null ? List.of()
                : recommendedActions.stream().map(Draft::clean).filter(a -> !a.isEmpty()).toList();
    }

    private static String clean(String s) {
        return s == null ? "" : s.strip();
    }
}
