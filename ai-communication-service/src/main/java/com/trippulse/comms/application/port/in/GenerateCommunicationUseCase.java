package com.trippulse.comms.application.port.in;

import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.comms.domain.OutcomeFacts;

import java.util.Optional;

/** Turn one saga outcome into one stored and published message. */
public interface GenerateCommunicationUseCase {

    /**
     * Idempotent per outcome id: a redelivered outcome publishes the stored message again and does
     * not call the LLM a second time. Empty when the outcome needs no message (NO_ACTION_NEEDED).
     */
    Optional<CommunicationMessage> handle(OutcomeFacts facts);
}
