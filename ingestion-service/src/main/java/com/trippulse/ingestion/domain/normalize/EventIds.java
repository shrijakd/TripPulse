package com.trippulse.ingestion.domain.normalize;

import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.domain.shared.DisruptionId;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Deterministic event ids: a name-based UUID of (source, sourceEventId).
 *
 * <p>Why not a random UUID: if a feed re-sends a message, or the Redis replay guard is down and
 * lets a duplicate through, the duplicate still gets the same eventId. Every downstream consumer
 * de-duplicates on eventId, so the guarantee holds end to end and does not depend on Redis alone.
 */
public final class EventIds {

    private EventIds() {
    }

    public static DisruptionId forSourceEvent(DisruptionSource source, String sourceEventId) {
        String name = source.name() + ":" + sourceEventId;
        return DisruptionId.of(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)).toString());
    }
}
