package com.trippulse.impact.application.port.in;

import com.trippulse.impact.domain.AlertEpisode;

import java.util.List;

/**
 * Read-only view of the engine's state, for operators and the demo.
 *
 * <p>Answers from this instance's state only. With several instances each holds a share of the
 * partitions; a dashboard would fan out to all of them (Kafka Streams exposes which instance
 * owns which key through its metadata API).
 */
public interface ImpactStateQuery {

    /** Episodes still open for alerts or still in effect. */
    List<AlertEpisode> episodes();

    /** Booking ids indexed under one impact key, at most {@code limit}, plus the total count. */
    IndexedBookings bookingsUnder(String impactKey, int limit);

    record IndexedBookings(String impactKey, long total, List<String> bookingIds) {
    }
}
