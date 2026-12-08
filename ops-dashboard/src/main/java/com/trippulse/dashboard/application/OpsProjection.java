package com.trippulse.dashboard.application;

import com.trippulse.dashboard.application.LiveUpdates.OpsDelta;
import com.trippulse.dashboard.application.LiveUpdates.OpsSnapshot;
import com.trippulse.dashboard.application.LiveUpdates.Removed;
import com.trippulse.dashboard.application.port.out.DashboardMetrics;
import com.trippulse.dashboard.application.port.out.OpsPublisher;
import com.trippulse.dashboard.domain.Changes;
import com.trippulse.dashboard.domain.OpsEvent;
import com.trippulse.dashboard.domain.OpsView;
import com.trippulse.dashboard.domain.Views.BookingView;
import com.trippulse.dashboard.domain.Views.DisruptionView;
import com.trippulse.dashboard.domain.Views.SagaView;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The view, made safe to share: Kafka threads apply events, a scheduler flushes batches to the
 * browsers, and HTTP threads take snapshots. One lock guards the view, its version and the set of
 * touched entities, so a snapshot and a delta always agree about which version they reflect.
 *
 * <p>Batching: a storm can produce thousands of events a second; browsers do not need each one.
 * Every flush (250 ms by default) sends the entities touched since the last flush, once each, in
 * their current state. Large batches are split so no single WebSocket frame grows without bound.
 * The publisher is called outside the lock, from the single scheduler thread, so deltas leave in
 * version order and a slow client never blocks Kafka consumption.
 */
public final class OpsProjection {

    private final OpsView view;
    private final OpsPublisher publisher;
    private final DashboardMetrics metrics;
    private final Clock clock;
    private final int maxEntitiesPerDelta;

    private final Changes touched = Changes.none();
    private long version;
    private long publishedVersion;

    public OpsProjection(OpsView view, OpsPublisher publisher, DashboardMetrics metrics, Clock clock,
                         int maxEntitiesPerDelta) {
        if (maxEntitiesPerDelta < 1) {
            throw new IllegalArgumentException("maxEntitiesPerDelta must be positive");
        }
        this.view = view;
        this.publisher = publisher;
        this.metrics = metrics;
        this.clock = clock;
        this.maxEntitiesPerDelta = maxEntitiesPerDelta;
    }

    /** Folds a batch of events into the view. Each event that changes something bumps the version. */
    public void apply(List<? extends OpsEvent> events) {
        synchronized (this) {
            for (OpsEvent event : events) {
                Changes changes = view.apply(event);
                if (!changes.isEmpty()) {
                    version++;
                    touched.addAll(changes);
                }
                metrics.eventApplied(kindOf(event), !changes.isEmpty());
            }
        }
    }

    /** Evicts what is too old, then sends everything touched since the last flush. */
    public void flush() {
        List<OpsDelta> deltas;
        synchronized (this) {
            Changes evicted = view.evict(clock.instant());
            if (!evicted.isEmpty()) {
                version++;
                touched.addAll(evicted);
            }
            if (touched.isEmpty()) {
                return;
            }
            deltas = split(publishedVersion, version, clock.instant());
            touched.clear();
            publishedVersion = version;
        }
        for (OpsDelta delta : deltas) {
            publisher.publish(delta);
            metrics.deltaPublished(delta.size());
        }
    }

    public OpsSnapshot snapshot() {
        synchronized (this) {
            return new OpsSnapshot(version, clock.instant(), view.disruptions(), view.bookings(), view.sagas());
        }
    }

    public Optional<SagaView> saga(String sagaId) {
        synchronized (this) {
            return view.saga(sagaId);
        }
    }

    public synchronized long version() {
        return version;
    }

    public synchronized int size() {
        return view.size();
    }

    // ---------------------------------------------------------------------------------------------

    private List<OpsDelta> split(long from, long to, Instant at) {
        List<OpsDelta> deltas = new ArrayList<>();
        Batch batch = new Batch();
        for (String key : touched.disruptions()) {
            Optional<DisruptionView> current = view.disruption(key);
            if (current.isPresent()) {
                batch.disruptions.add(current.get());
            } else {
                batch.removedDisruptions.add(key);
            }
            batch = flushIfFull(batch, deltas, from, to, at);
        }
        for (String id : touched.bookings()) {
            Optional<BookingView> current = view.booking(id);
            if (current.isPresent()) {
                batch.bookings.add(current.get());
            } else {
                batch.removedBookings.add(id);
            }
            batch = flushIfFull(batch, deltas, from, to, at);
        }
        for (String id : touched.sagas()) {
            Optional<SagaView> current = view.saga(id);
            if (current.isPresent()) {
                batch.sagas.add(current.get());
            } else {
                batch.removedSagas.add(id);
            }
            batch = flushIfFull(batch, deltas, from, to, at);
        }
        if (batch.size() > 0) {
            deltas.add(batch.toDelta(from, to, at));
        }
        return deltas;
    }

    private Batch flushIfFull(Batch batch, List<OpsDelta> deltas, long from, long to, Instant at) {
        if (batch.size() < maxEntitiesPerDelta) {
            return batch;
        }
        deltas.add(batch.toDelta(from, to, at));
        return new Batch();
    }

    private static String kindOf(OpsEvent event) {
        return switch (event) {
            case OpsEvent.DisruptionObserved e -> "disruption";
            case OpsEvent.ImpactObserved e -> "impact";
            case OpsEvent.SagaProgressed e -> "progress";
            case OpsEvent.OutcomeDecided e -> "outcome";
            case OpsEvent.MessageGenerated e -> "message";
        };
    }

    private static final class Batch {
        final List<DisruptionView> disruptions = new ArrayList<>();
        final List<BookingView> bookings = new ArrayList<>();
        final List<SagaView> sagas = new ArrayList<>();
        final List<String> removedDisruptions = new ArrayList<>();
        final List<String> removedBookings = new ArrayList<>();
        final List<String> removedSagas = new ArrayList<>();

        int size() {
            return disruptions.size() + bookings.size() + sagas.size() + removedDisruptions.size()
                    + removedBookings.size() + removedSagas.size();
        }

        OpsDelta toDelta(long from, long to, Instant at) {
            Removed removed = removedDisruptions.isEmpty() && removedBookings.isEmpty() && removedSagas.isEmpty()
                    ? Removed.NONE
                    : new Removed(List.copyOf(removedDisruptions), List.copyOf(removedBookings), List.copyOf(removedSagas));
            return new OpsDelta(from, to, at, List.copyOf(disruptions), List.copyOf(bookings), List.copyOf(sagas), removed);
        }
    }

}
