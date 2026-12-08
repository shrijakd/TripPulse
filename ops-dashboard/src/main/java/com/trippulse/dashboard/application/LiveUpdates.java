package com.trippulse.dashboard.application;

import com.trippulse.dashboard.domain.Views.BookingView;
import com.trippulse.dashboard.domain.Views.DisruptionView;
import com.trippulse.dashboard.domain.Views.SagaView;

import java.time.Instant;
import java.util.List;

/**
 * What browsers receive. Every change to the view bumps a version number.
 *
 * <p>Client protocol (no lost or doubled updates, whatever the timing):
 * <ol>
 *   <li>subscribe to the delta stream and buffer what arrives;</li>
 *   <li>fetch a snapshot, which says which version it reflects;</li>
 *   <li>apply buffered and later deltas whose {@code toVersion} is newer than the snapshot. Deltas
 *       carry the full current state of each entity, so applying one twice is harmless;</li>
 *   <li>after a reconnect, start again at 1.</li>
 * </ol>
 */
public final class LiveUpdates {

    private LiveUpdates() {
    }

    public record OpsSnapshot(long version, Instant at, List<DisruptionView> disruptions, List<BookingView> bookings,
                              List<SagaView> sagas) {
    }

    /**
     * Changes from {@code fromVersion} (exclusive) to {@code toVersion} (inclusive). A large batch is
     * split into several deltas with the same versions; each is safe to apply on its own.
     */
    public record OpsDelta(long fromVersion, long toVersion, Instant at, List<DisruptionView> disruptions,
                           List<BookingView> bookings, List<SagaView> sagas, Removed removed) {

        public int size() {
            return disruptions.size() + bookings.size() + sagas.size() + removed.size();
        }
    }

    public record Removed(List<String> disruptions, List<String> bookings, List<String> sagas) {

        public static final Removed NONE = new Removed(List.of(), List.of(), List.of());

        public int size() {
            return disruptions.size() + bookings.size() + sagas.size();
        }
    }
}
