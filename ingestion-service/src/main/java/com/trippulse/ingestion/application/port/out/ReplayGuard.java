package com.trippulse.ingestion.application.port.out;

import com.trippulse.domain.shared.DisruptionId;

/** Remembers which events were already published, so feed replays are dropped at the edge. */
public interface ReplayGuard {

    /** Atomically claims the id. True if this is the first time it is seen (within the TTL). */
    boolean claim(DisruptionId eventId);

    /** Undoes a claim after a failed publish, so the feed's retry is not mistaken for a duplicate. */
    void release(DisruptionId eventId);
}
