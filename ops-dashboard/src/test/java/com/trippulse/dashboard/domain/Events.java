package com.trippulse.dashboard.domain;

import com.trippulse.dashboard.domain.OpsEvent.DisruptionObserved;
import com.trippulse.dashboard.domain.OpsEvent.ImpactObserved;
import com.trippulse.dashboard.domain.OpsEvent.MessageGenerated;
import com.trippulse.dashboard.domain.OpsEvent.OutcomeDecided;
import com.trippulse.dashboard.domain.OpsEvent.SagaProgressed;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Compact builders for dashboard events in tests. */
public final class Events {

    public static final Instant T0 = Instant.parse("2026-12-07T10:00:00Z");
    public static final String FCO = "LOC:FCO";

    private Events() {
    }

    public static Instant at(int seconds) {
        return T0.plusSeconds(seconds);
    }

    public static DisruptionObserved alert(String eventId, String key, String level, int second) {
        return new DisruptionObserved(eventId, key, "LOCATION", "AIRPORT_CLOSURE", level, at(second),
                at(second).plus(Duration.ofHours(2)), "Storm at " + key, Places.forDisruption("LOCATION", key, null, null),
                "SIMULATOR", at(second));
    }

    public static ImpactObserved impact(String bookingId, String key, int second) {
        return new ImpactObserved("imp-" + bookingId, bookingId, "Ada " + bookingId, "en", "dis-1", key,
                "AIRPORT_CLOSURE", "HIGH", 70, 2, at(second));
    }

    public static SagaProgressed progress(String sagaId, String bookingId, long sequence, String step,
                                          String stepStatus, String sagaStatus, int second) {
        return new SagaProgressed(sagaId, bookingId, "imp-" + bookingId, step, stepStatus, sagaStatus, 1, null, sequence,
                at(second));
    }

    public static OutcomeDecided outcome(String sagaId, String bookingId, String outcome, int second) {
        return new OutcomeDecided("out-" + sagaId, sagaId, bookingId, "imp-" + bookingId, outcome,
                "MANUAL_REVIEW".equals(outcome) ? "HOLD_TOUR" : null, null, "Ada " + bookingId, at(second));
    }

    public static MessageGenerated message(String messageId, String sagaId, String bookingId, int second) {
        return new MessageGenerated(messageId, sagaId, bookingId, "REBOOKED", "LLM", null, "en", "Your trip has changed",
                bookingId + " rebooked", List.of(), at(second));
    }
}
