package com.trippulse.comms.domain;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** One message per outcome: the id is derived from the outcome id, so a redelivery maps to the same message. */
public final class MessageIds {

    private MessageIds() {
    }

    public static UUID forOutcome(String outcomeId) {
        return UUID.nameUUIDFromBytes(("comms:" + outcomeId).getBytes(StandardCharsets.UTF_8));
    }
}
