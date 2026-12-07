package com.trippulse.comms.application.port.out;

import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.comms.domain.GenerationMode;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** The message log: one row per outcome, the record of what each customer was told. */
public interface CommunicationRepository {

    Optional<CommunicationMessage> findByOutcomeId(String outcomeId);

    Optional<CommunicationMessage> findById(UUID messageId);

    /**
     * Stores the message unless one already exists for its outcome, and returns the stored one.
     * When two instances race on the same outcome, both get the winner's message back, and only
     * the winner sees {@code inserted == true}.
     */
    Saved saveIfAbsent(CommunicationMessage message);

    List<CommunicationMessage> find(String bookingId, GenerationMode mode, int limit);

    /** Counts for the stats endpoint: by generation mode, by fallback reason, by guardrail rule. */
    Map<String, Map<String, Long>> stats();

    record Saved(CommunicationMessage message, boolean inserted) {
    }
}
