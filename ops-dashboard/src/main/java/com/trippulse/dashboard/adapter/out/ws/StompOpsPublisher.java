package com.trippulse.dashboard.adapter.out.ws;

import com.trippulse.dashboard.application.LiveUpdates.OpsDelta;
import com.trippulse.dashboard.application.port.out.OpsPublisher;
import org.springframework.messaging.simp.SimpMessagingTemplate;

/** Broadcasts deltas on {@code /topic/ops}; the simple broker fans them out to every subscriber. */
public final class StompOpsPublisher implements OpsPublisher {

    public static final String TOPIC = "/topic/ops";

    private final SimpMessagingTemplate template;

    public StompOpsPublisher(SimpMessagingTemplate template) {
        this.template = template;
    }

    @Override
    public void publish(OpsDelta delta) {
        template.convertAndSend(TOPIC, delta);
    }
}
