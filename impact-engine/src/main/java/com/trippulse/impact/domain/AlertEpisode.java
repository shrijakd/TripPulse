package com.trippulse.impact.domain;

import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.shared.Preconditions;

import java.time.Duration;
import java.time.Instant;

/**
 * A run of repeated alerts about the same thing: the same disruption type on the same impact key.
 *
 * <p>Feeds re-issue alerts constantly (a weather service every 15 minutes, an airline on every
 * estimate change). Acting on each one would start a rebooking per re-issue. The engine folds them
 * into an episode and reassesses bookings only when the episode opens or escalates.
 *
 * @param episodeId           event id of the alert that opened the episode; stable for its lifetime
 * @param effective           the alert the engine currently acts on: the opening alert or the
 *                            latest escalation. Merged alerts never replace it.
 * @param effectiveIngestedAt when {@code effective} entered TripPulse (start of the latency clock)
 * @param openedAt            ingestion time of the opening alert
 * @param lastSeenAt          ingestion time of the latest alert folded in, whatever the decision
 * @param revision            0 when opened, +1 per escalation. Part of every impact id.
 * @param alertCount          raw alerts folded into the episode, the opening one included
 */
public record AlertEpisode(
        String episodeId,
        Disruption effective,
        Instant effectiveIngestedAt,
        Instant openedAt,
        Instant lastSeenAt,
        int revision,
        int alertCount) {

    public AlertEpisode {
        Preconditions.requireNonBlank(episodeId, "episodeId");
        Preconditions.requireNonNull(effective, "effective");
        Preconditions.requireNonNull(effectiveIngestedAt, "effectiveIngestedAt");
        Preconditions.requireNonNull(openedAt, "openedAt");
        Preconditions.requireNonNull(lastSeenAt, "lastSeenAt");
        Preconditions.require(revision >= 0, "revision must be >= 0");
        Preconditions.require(alertCount >= 1, "alertCount must be >= 1");
    }

    static AlertEpisode open(Disruption alert, Instant ingestedAt) {
        return new AlertEpisode(alert.id().value(), alert, ingestedAt, ingestedAt, ingestedAt, 0, 1);
    }

    /** Same key {@link Disruption#deduplicationKey()} uses: type plus impact key. */
    public String deduplicationKey() {
        return effective.deduplicationKey();
    }

    /** True while a new alert arriving at {@code at} still belongs to this episode. */
    public boolean acceptsAlertAt(Instant at, Duration quietPeriod) {
        return !at.isAfter(lastSeenAt.plus(quietPeriod));
    }

    /** True while the disruption is still in effect, so a booking made now can still be hit. */
    public boolean inEffectAt(Instant now) {
        return now.isBefore(effective.window().end());
    }

    /** The episode can be forgotten once it neither accepts alerts nor is in effect. */
    public boolean expiredAt(Instant now, Duration quietPeriod) {
        return !acceptsAlertAt(now, quietPeriod) && !inEffectAt(now);
    }

    AlertEpisode merged(Instant at) {
        return new AlertEpisode(episodeId, effective, effectiveIngestedAt, openedAt, latest(at),
                revision, alertCount + 1);
    }

    AlertEpisode escalated(Disruption alert, Instant at) {
        return new AlertEpisode(episodeId, alert, at, openedAt, latest(at), revision + 1, alertCount + 1);
    }

    /** Alerts can arrive slightly out of order; lastSeenAt never moves backwards. */
    private Instant latest(Instant at) {
        return at.isAfter(lastSeenAt) ? at : lastSeenAt;
    }
}
