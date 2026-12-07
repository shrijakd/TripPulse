package com.trippulse.comms.adapter.out.ai;

import com.trippulse.comms.application.port.out.MessageDrafter;
import com.trippulse.comms.domain.FactSheet;

/** Used when spring.ai.model.chat=none: every message is written from the template. */
public class DisabledMessageDrafter implements MessageDrafter {

    @Override
    public boolean enabled() {
        return false;
    }

    @Override
    public String describe() {
        return "none";
    }

    @Override
    public Drafted draft(FactSheet sheet) {
        throw new IllegalStateException("no LLM provider is configured");
    }
}
