package com.trippulse.domain.disruption;

import com.trippulse.domain.shared.DisruptionId;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.domain.shared.Preconditions;
import com.trippulse.domain.shared.TimeWindow;

import java.time.Duration;
import java.time.Instant;

/**
 * A normalised disruption: something happened to one flight, location or supplier during a window.
 *
 * <p>Invariants enforced here (not in each service) so that no adapter can publish a disruption the
 * rest of the system cannot reason about:
 * <ul>
 *   <li>the scope type matches the disruption type (a flight delay is keyed by a flight);</li>
 *   <li>a flight delay carries a positive delay; other types carry none.</li>
 * </ul>
 *
 * @param sourceEventId identifier from the upstream feed, used to drop exact replays
 * @param window        when the disruption is in effect. For flights: scheduled departure to the
 *                      estimated departure (delay) or end of the operating day (cancellation).
 */
public record Disruption(
        DisruptionId id,
        String sourceEventId,
        DisruptionType type,
        DisruptionSource source,
        ImpactKey scope,
        AlertLevel level,
        TimeWindow window,
        Duration delay,
        String description,
        Instant occurredAt) {

    public Disruption {
        Preconditions.requireNonNull(id, "id");
        Preconditions.requireNonBlank(sourceEventId, "sourceEventId");
        Preconditions.requireNonNull(type, "type");
        Preconditions.requireNonNull(source, "source");
        Preconditions.requireNonNull(scope, "scope");
        Preconditions.requireNonNull(level, "level");
        Preconditions.requireNonNull(window, "window");
        Preconditions.requireNonNull(occurredAt, "occurredAt");
        delay = delay == null ? Duration.ZERO : delay;
        description = description == null ? "" : description;

        Preconditions.require(scope.scopeType() == type.requiredScope(),
                type + " must be scoped to " + type.requiredScope() + " but was " + scope.scopeType());
        if (type == DisruptionType.FLIGHT_DELAY) {
            Preconditions.require(delay.isPositive(), "FLIGHT_DELAY requires a positive delay");
        } else {
            Preconditions.require(delay.isZero(), type + " must not carry a delay");
        }
    }

    /**
     * Key used to group repeated alerts about the same thing. Feeds re-send the same delay every few
     * minutes with slightly different numbers; the impact engine windows on this key so one storm
     * triggers one rebooking per booking, not twenty.
     */
    public String deduplicationKey() {
        return type + "|" + scope.value();
    }
}
