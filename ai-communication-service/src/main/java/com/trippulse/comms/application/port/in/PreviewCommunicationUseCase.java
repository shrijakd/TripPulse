package com.trippulse.comms.application.port.in;

import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.comms.domain.OutcomeFacts;

/**
 * Writes the message for an outcome without storing or publishing it: for trying prompts and
 * guardrails by hand. It does call the LLM when one is configured.
 */
public interface PreviewCommunicationUseCase {

    Preview preview(OutcomeFacts facts);

    /** The fact sheet the model was shown, and the message that would have been sent. */
    record Preview(String factSheet, CommunicationMessage message) {
    }
}
