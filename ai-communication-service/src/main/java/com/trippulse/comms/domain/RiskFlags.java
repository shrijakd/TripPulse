package com.trippulse.comms.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * Risk flags for the agent, derived from the facts by code. They decide what an agent looks at
 * first, so they are not left to the model: the same outcome always gets the same flags, whether
 * the summary text came from the LLM or from the template.
 */
public final class RiskFlags {

    public static final String TRIP_STILL_AFFECTED = "TRIP_STILL_AFFECTED";
    public static final String ORIGINAL_RESERVATIONS_UNCERTAIN = "ORIGINAL_RESERVATIONS_UNCERTAIN";
    public static final String ITEM_CANCELLED_WITHOUT_REPLACEMENT = "ITEM_CANCELLED_WITHOUT_REPLACEMENT";
    public static final String CRITICAL_SEVERITY = "CRITICAL_SEVERITY";
    public static final String NEW_TIME_DIFFERS = "NEW_TIME_DIFFERS";

    private RiskFlags() {
    }

    public static List<String> of(OutcomeFacts facts) {
        List<String> flags = new ArrayList<>();
        switch (facts.status()) {
            case ROLLED_BACK, REJECTED -> flags.add(TRIP_STILL_AFFECTED);
            case MANUAL_REVIEW -> {
                flags.add(TRIP_STILL_AFFECTED);
                flags.add(ORIGINAL_RESERVATIONS_UNCERTAIN);
            }
            case REBOOKED, NO_ACTION_NEEDED -> {
            }
        }
        if (!facts.cancelledItems().isEmpty()) {
            flags.add(ITEM_CANCELLED_WITHOUT_REPLACEMENT);
        }
        if (facts.newArrangements().stream().anyMatch(c -> !c.newWindow().start().equals(c.originalWindow().start()))) {
            flags.add(NEW_TIME_DIFFERS);
        }
        if ("CRITICAL".equals(facts.severityBand())) {
            flags.add(CRITICAL_SEVERITY);
        }
        return List.copyOf(flags);
    }
}
