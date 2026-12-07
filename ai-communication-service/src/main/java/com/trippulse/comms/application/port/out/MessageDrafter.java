package com.trippulse.comms.application.port.out;

import com.trippulse.comms.domain.Draft;
import com.trippulse.comms.domain.FactSheet;

/**
 * Writes a draft from a fact sheet. Implemented with Spring AI; the provider behind it is a
 * deployment choice. Implementations do not retry, time out or fall back themselves: the
 * application service owns those decisions, so they are the same for every provider.
 */
public interface MessageDrafter {

    /** False when no provider is configured: the service goes straight to the template. */
    boolean enabled();

    /** "anthropic/claude-opus-5-5", or "none". */
    String describe();

    /**
     * @throws DraftUnparseableException the model answered but not with the requested JSON
     * @throws RuntimeException any provider or transport failure
     */
    Drafted draft(FactSheet sheet);

    /** A draft and the model that actually wrote it (as the provider reports it). */
    record Drafted(Draft draft, String model) {
    }
}
