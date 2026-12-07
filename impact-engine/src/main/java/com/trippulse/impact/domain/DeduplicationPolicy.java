package com.trippulse.impact.domain;

import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.shared.Preconditions;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Folds repeated alerts into episodes. Pure: no clock, no I/O.
 *
 * <p>Time is the alert's <b>ingestion time</b> (event time), not processing time. If the engine
 * falls behind and reads an hour of alerts in one go, they still de-duplicate exactly as they
 * would have live, and a replay after a crash reaches the same decisions.
 *
 * <p>An alert about an open episode <b>escalates</b> it when any of these holds:
 * <ul>
 *   <li>the alert level rises (MODERATE to HIGH);</li>
 *   <li>a delay grows by at least {@code delayStep} (45 min to 2 h: yes; 45 to 50 min: no);</li>
 *   <li>the disruption window ends at least {@code windowExtension} later.</li>
 * </ul>
 * Anything else is a re-issue and is merged. Improvements (shorter delay, lower level) are merged
 * too: rebooking a customer back is the orchestrator's decision, not a new disruption.
 */
public final class DeduplicationPolicy {

    private final Duration quietPeriod;
    private final Duration delayStep;
    private final Duration windowExtension;

    /**
     * @param quietPeriod     an episode closes when no alert arrives for this long
     * @param delayStep       delay growth that counts as an escalation
     * @param windowExtension window-end extension that counts as an escalation
     */
    public DeduplicationPolicy(Duration quietPeriod, Duration delayStep, Duration windowExtension) {
        this.quietPeriod = positive(quietPeriod, "quietPeriod");
        this.delayStep = positive(delayStep, "delayStep");
        this.windowExtension = positive(windowExtension, "windowExtension");
    }

    public Duration quietPeriod() {
        return quietPeriod;
    }

    public EpisodeDecision decide(Optional<AlertEpisode> current, Disruption alert, Instant ingestedAt) {
        Preconditions.requireNonNull(current, "current");
        Preconditions.requireNonNull(alert, "alert");
        Preconditions.requireNonNull(ingestedAt, "ingestedAt");

        if (current.isEmpty() || !current.get().acceptsAlertAt(ingestedAt, quietPeriod)) {
            return new EpisodeDecision.Opened(AlertEpisode.open(alert, ingestedAt));
        }
        AlertEpisode episode = current.get();
        Preconditions.require(episode.deduplicationKey().equals(alert.deduplicationKey()),
                "alert " + alert.deduplicationKey() + " does not belong to episode " + episode.deduplicationKey());

        if (alert.id().value().equals(episode.episodeId()) || alert.id().equals(episode.effective().id())) {
            return new EpisodeDecision.Replayed(episode);
        }
        String escalation = escalation(episode.effective(), alert);
        return escalation == null
                ? new EpisodeDecision.Merged(episode.merged(ingestedAt))
                : new EpisodeDecision.Escalated(episode.escalated(alert, ingestedAt), escalation);
    }

    private String escalation(Disruption previous, Disruption next) {
        if (next.level().compareTo(previous.level()) > 0) {
            return "alert level " + previous.level() + " -> " + next.level();
        }
        if (next.delay().minus(previous.delay()).compareTo(delayStep) >= 0) {
            return "delay " + previous.delay().toMinutes() + " -> " + next.delay().toMinutes() + " min";
        }
        if (Duration.between(previous.window().end(), next.window().end()).compareTo(windowExtension) >= 0) {
            return "window extended to " + next.window().end();
        }
        return null;
    }

    private static Duration positive(Duration d, String name) {
        Preconditions.requireNonNull(d, name);
        Preconditions.require(d.isPositive(), name + " must be positive");
        return d;
    }
}
