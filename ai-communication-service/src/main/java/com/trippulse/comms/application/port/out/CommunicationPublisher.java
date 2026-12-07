package com.trippulse.comms.application.port.out;

import com.trippulse.comms.domain.CommunicationMessage;

/** Publishes a stored message to comms.generated. Blocks until the broker has acknowledged it. */
public interface CommunicationPublisher {

    void publish(CommunicationMessage message);
}
