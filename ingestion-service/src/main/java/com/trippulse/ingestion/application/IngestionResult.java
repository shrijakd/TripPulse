package com.trippulse.ingestion.application;

/**
 * What happened to one feed message.
 *
 * @param eventId deterministic id of the (would-be) disruption event
 * @param reason  why it was ignored or treated as a duplicate; null when published
 */
public record IngestionResult(Outcome outcome, String eventId, String reason) {

    public enum Outcome {
        /** Normalised and durably written to disruptions.raw. */
        PUBLISHED,
        /** Already published within the replay window. */
        DUPLICATE,
        /** Well formed, but nothing to act on (on-time flight, minor weather ...). */
        IGNORED
    }

    static IngestionResult published(String eventId) {
        return new IngestionResult(Outcome.PUBLISHED, eventId, null);
    }

    static IngestionResult duplicate(String eventId) {
        return new IngestionResult(Outcome.DUPLICATE, eventId, "already published");
    }

    static IngestionResult ignored(String eventId, String reason) {
        return new IngestionResult(Outcome.IGNORED, eventId, reason);
    }
}
