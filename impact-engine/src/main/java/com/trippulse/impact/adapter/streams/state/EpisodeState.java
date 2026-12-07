package com.trippulse.impact.adapter.streams.state;

import com.trippulse.domain.disruption.AlertLevel;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.shared.DisruptionId;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.domain.shared.TimeWindow;
import com.trippulse.impact.domain.AlertEpisode;

import java.time.Duration;
import java.time.Instant;

/**
 * Stored form of an {@link AlertEpisode}: flat, primitive fields, serialised as JSON.
 *
 * <p>A changelog topic is a contract with the next version of this service: after an upgrade the
 * new code restores what the old code wrote. Hence a separate, versioned DTO ({@code v}) rather
 * than serialising domain objects, whose shape is free to change.
 */
public record EpisodeState(
        int v,
        String episodeId,
        int revision,
        int alertCount,
        Instant openedAt,
        Instant lastSeenAt,
        Instant effectiveIngestedAt,
        String eventId,
        String sourceEventId,
        String type,
        String source,
        String scopeKey,
        String level,
        Instant windowStart,
        Instant windowEnd,
        long delayMinutes,
        String description,
        Instant occurredAt) {

    public static final int FORMAT = 1;

    public static EpisodeState of(AlertEpisode e) {
        Disruption d = e.effective();
        return new EpisodeState(FORMAT, e.episodeId(), e.revision(), e.alertCount(), e.openedAt(), e.lastSeenAt(),
                e.effectiveIngestedAt(), d.id().value(), d.sourceEventId(), d.type().name(), d.source().name(),
                d.scope().value(), d.level().name(), d.window().start(), d.window().end(), d.delay().toMinutes(),
                d.description(), d.occurredAt());
    }

    public AlertEpisode toDomain() {
        Disruption d = new Disruption(DisruptionId.of(eventId), sourceEventId, DisruptionType.valueOf(type),
                DisruptionSource.valueOf(source), ImpactKey.parse(scopeKey), AlertLevel.valueOf(level),
                TimeWindow.of(windowStart, windowEnd), Duration.ofMinutes(delayMinutes), description, occurredAt);
        return new AlertEpisode(episodeId, d, effectiveIngestedAt, openedAt, lastSeenAt, revision, alertCount);
    }
}
