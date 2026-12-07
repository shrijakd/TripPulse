package com.trippulse.impact.application;

import com.trippulse.domain.impact.ImpactAssessment;
import com.trippulse.domain.shared.Preconditions;
import com.trippulse.impact.domain.AlertEpisode;

/**
 * One booking hit by one episode revision: what the engine publishes.
 *
 * @param impactId       deterministic id (see {@link com.trippulse.impact.domain.ImpactIds})
 * @param bookingVersion booking version the assessment was made against
 */
public record BookingImpact(String impactId, AlertEpisode episode, long bookingVersion, ImpactAssessment assessment) {

    public BookingImpact {
        Preconditions.requireNonBlank(impactId, "impactId");
        Preconditions.requireNonNull(episode, "episode");
        Preconditions.requireNonNull(assessment, "assessment");
    }
}
