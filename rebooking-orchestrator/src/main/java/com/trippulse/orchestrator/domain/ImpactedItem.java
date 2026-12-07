package com.trippulse.orchestrator.domain;

import com.trippulse.domain.impact.ImpactKind;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * One item the impact engine says is affected, with the booking's view of it at assessment time.
 *
 * @param availableFrom earliest time the item could start again; empty for a directly hit flight
 */
public record ImpactedItem(ItemSnapshot item, ImpactKind kind, String reason, Instant availableFrom) {

    public ImpactedItem {
        Objects.requireNonNull(item, "item");
        Objects.requireNonNull(kind, "kind");
        reason = reason == null ? "" : reason;
    }

    public Optional<Instant> resumeTime() {
        return Optional.ofNullable(availableFrom);
    }
}
