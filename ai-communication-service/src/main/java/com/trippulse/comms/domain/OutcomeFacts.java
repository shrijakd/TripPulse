package com.trippulse.comms.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Everything the service knows about one saga outcome, and so everything a message may say.
 * Built from the RebookingOutcome event; nothing else is looked up.
 */
public record OutcomeFacts(
        String outcomeId,
        String sagaId,
        String bookingId,
        String impactId,
        String disruptionId,
        String disruptionType,
        String disruptionScopeKey,
        Window disruptionWindow,
        String severityBand,
        OutcomeStatus status,
        Customer customer,
        List<ItemChange> changes,
        String failedStep,
        String failureReason,
        Instant disruptionIngestedAt,
        Instant decidedAt) {

    public OutcomeFacts {
        Objects.requireNonNull(outcomeId, "outcomeId");
        Objects.requireNonNull(sagaId, "sagaId");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(disruptionType, "disruptionType");
        Objects.requireNonNull(disruptionWindow, "disruptionWindow");
        Objects.requireNonNull(severityBand, "severityBand");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(customer, "customer");
        Objects.requireNonNull(decidedAt, "decidedAt");
        changes = changes == null ? List.of() : List.copyOf(changes);
    }

    /** Items that now have a new hotel, tour, guide or coach (only on a REBOOKED outcome). */
    public List<ItemChange> newArrangements() {
        return status.changedTheTrip()
                ? changes.stream().filter(c -> c.action().hasNewArrangement()).toList()
                : List.of();
    }

    /** Items dropped without a replacement (only on a REBOOKED outcome). */
    public List<ItemChange> cancelledItems() {
        return status.changedTheTrip()
                ? changes.stream().filter(c -> c.action() == ChangeAction.CANCELLED).toList()
                : List.of();
    }
}
