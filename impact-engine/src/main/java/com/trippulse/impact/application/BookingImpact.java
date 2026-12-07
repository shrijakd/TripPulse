package com.trippulse.impact.application;

import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.impact.ImpactAssessment;
import com.trippulse.domain.shared.Preconditions;
import com.trippulse.impact.domain.AlertEpisode;

/**
 * One booking hit by one episode revision: what the engine publishes.
 *
 * @param impactId deterministic id (see {@link com.trippulse.impact.domain.ImpactIds})
 * @param booking  the booking as assessed; its items and customer enrich the published event
 */
public record BookingImpact(String impactId, AlertEpisode episode, Booking booking, ImpactAssessment assessment) {

    public BookingImpact {
        Preconditions.requireNonBlank(impactId, "impactId");
        Preconditions.requireNonNull(episode, "episode");
        Preconditions.requireNonNull(booking, "booking");
        Preconditions.requireNonNull(assessment, "assessment");
    }

    /** Booking version the assessment was made against. */
    public long bookingVersion() {
        return booking.version();
    }
}
