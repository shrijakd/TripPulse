package com.trippulse.impact.domain;

import com.trippulse.domain.shared.BookingId;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Deterministic impact ids.
 *
 * <p>The same episode revision assessed against the same booking version always gets the same id,
 * whichever path produced it (a disruption arriving, or a booking arriving during a disruption)
 * and however often it is replayed. The orchestrator de-duplicates on this id.
 *
 * <p>A new revision (escalation) or a new booking version (the trip changed) gets a new id on
 * purpose: both are new facts the orchestrator has to act on.
 */
public final class ImpactIds {

    private ImpactIds() {
    }

    public static String of(AlertEpisode episode, BookingId bookingId, long bookingVersion) {
        String name = "impact:" + episode.episodeId() + ":" + episode.revision() + ":" + bookingId + ":" + bookingVersion;
        return UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
