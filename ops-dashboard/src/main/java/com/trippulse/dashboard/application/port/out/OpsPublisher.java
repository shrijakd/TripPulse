package com.trippulse.dashboard.application.port.out;

import com.trippulse.dashboard.application.LiveUpdates.OpsDelta;

/** Pushes a batch of changes to every connected browser. */
public interface OpsPublisher {

    void publish(OpsDelta delta);
}
