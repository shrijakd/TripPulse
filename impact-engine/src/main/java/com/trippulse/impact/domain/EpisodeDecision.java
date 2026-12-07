package com.trippulse.impact.domain;

/** What the de-duplication policy decided about one incoming alert. */
public sealed interface EpisodeDecision {

    /** The episode after this alert. Always the one to store. */
    AlertEpisode episode();

    /** True if bookings must be (re)assessed because of this alert. */
    default boolean triggersAssessment() {
        return this instanceof Opened || this instanceof Escalated;
    }

    /** Label for metrics and logs. */
    default String label() {
        return switch (this) {
            case Opened ignored -> "opened";
            case Escalated ignored -> "escalated";
            case Merged ignored -> "merged";
            case Replayed ignored -> "replayed";
        };
    }

    /** First alert, or the first after a quiet period: a new episode. */
    record Opened(AlertEpisode episode) implements EpisodeDecision {
    }

    /** The situation got materially worse: reassess with this alert as the effective one. */
    record Escalated(AlertEpisode episode, String reason) implements EpisodeDecision {
    }

    /** A re-issue with nothing materially new: counted, not acted on. */
    record Merged(AlertEpisode episode) implements EpisodeDecision {
    }

    /** The exact alert the episode already acts on, delivered again: ignored entirely. */
    record Replayed(AlertEpisode episode) implements EpisodeDecision {
    }
}
