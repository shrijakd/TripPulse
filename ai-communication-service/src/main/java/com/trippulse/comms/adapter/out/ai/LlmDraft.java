package com.trippulse.comms.adapter.out.ai;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.trippulse.comms.domain.Draft;

import java.util.List;

/**
 * The JSON shape the model is asked for. Spring AI derives the JSON Schema in the prompt from this
 * record, descriptions included, and parses the answer back into it.
 */
@JsonPropertyOrder({"customerSubject", "customerBody", "agentHeadline", "agentSummary", "recommendedActions"})
record LlmDraft(
        @JsonPropertyDescription("Subject of the customer message: one short line in the customer's language.")
        String customerSubject,
        @JsonPropertyDescription("Body of the customer message in the customer's language, addressed to them by "
                + "first name, under 150 words. Plain text; line breaks allowed.")
        String customerBody,
        @JsonPropertyDescription("One-line headline for the travel agent, in English.")
        String agentHeadline,
        @JsonPropertyDescription("Summary for the travel agent in English: 2 to 4 factual sentences.")
        String agentSummary,
        @JsonPropertyDescription("Up to 4 concrete next steps for the travel agent, in English.")
        List<String> recommendedActions) {

    Draft toDraft() {
        return new Draft(customerSubject, customerBody, agentHeadline, agentSummary, recommendedActions);
    }
}
