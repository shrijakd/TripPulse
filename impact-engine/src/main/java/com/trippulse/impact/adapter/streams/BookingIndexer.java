package com.trippulse.impact.adapter.streams;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.contracts.Topics;
import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.impact.adapter.avro.AvroMapping;
import com.trippulse.impact.adapter.streams.state.BookingKeysState;
import com.trippulse.impact.application.port.out.ImpactMetrics;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Step 1 of the index: runs on {@code bookings.itinerary} partitions (keyed by bookingId) and turns
 * each booking update into one index update per impact key, keyed {@code impactKey \0 bookingId}.
 * A null value removes that index entry.
 *
 * <ul>
 *   <li>Older versions than the one already indexed are dropped (out-of-order delivery, replays).</li>
 *   <li>Keys the booking no longer exposes (an item removed, the trip cancelled) are removed.</li>
 *   <li>Cancelled and completed trips are removed from the index entirely: they cannot be disrupted.</li>
 * </ul>
 */
final class BookingIndexer implements Processor<String, BookingItinerary, String, BookingItinerary> {

    private static final Logger log = LoggerFactory.getLogger(BookingIndexer.class);

    private final ImpactMetrics metrics;
    private ProcessorContext<String, BookingItinerary> context;
    private KeyValueStore<String, BookingKeysState> versions;

    BookingIndexer(ImpactMetrics metrics) {
        this.metrics = metrics;
    }

    @Override
    public void init(ProcessorContext<String, BookingItinerary> context) {
        this.context = context;
        this.versions = context.getStateStore(StoreNames.BOOKING_VERSIONS);
    }

    @Override
    public void process(Record<String, BookingItinerary> record) {
        String bookingId = record.key();
        BookingItinerary itinerary = record.value();
        if (bookingId == null) {
            reject("missing key");
            return;
        }
        BookingKeysState previous = versions.get(bookingId);

        if (itinerary == null) {                       // tombstone: the booking was deleted
            if (previous != null) {
                previous.impactKeys().forEach(k -> forward(record, k, bookingId, null));
                versions.delete(bookingId);
            }
            metrics.booking("removed");
            return;
        }
        if (!bookingId.equals(itinerary.getBookingId())) {
            reject("key " + bookingId + " does not match bookingId " + itinerary.getBookingId());
            return;
        }
        if (previous != null && itinerary.getVersion() <= previous.version()) {
            metrics.booking("stale");
            return;
        }

        Set<String> keys;
        try {
            Booking booking = AvroMapping.toDomain(itinerary);
            keys = new LinkedHashSet<>();
            if (booking.isActive()) {
                booking.impactKeys().stream().map(ImpactKey::value).forEach(keys::add);
            }
        } catch (IllegalArgumentException e) {
            reject(e.getMessage());
            return;
        }

        if (previous != null) {
            previous.impactKeys().stream().filter(k -> !keys.contains(k))
                    .forEach(k -> forward(record, k, bookingId, null));
        }
        keys.forEach(k -> forward(record, k, bookingId, itinerary));
        versions.put(bookingId, BookingKeysState.of(itinerary.getVersion(), List.copyOf(keys)));
        metrics.booking(keys.isEmpty() ? "removed" : "indexed");
    }

    private void forward(Record<String, BookingItinerary> source, String impactKey, String bookingId,
                         BookingItinerary value) {
        // The booking's headers ride along on the internal repartition topic, so the trace that
        // started at ingestion reaches BookingIndexWriter.
        context.forward(new Record<>(StateKeys.indexKey(impactKey, bookingId), value, source.timestamp(), source.headers()));
    }

    /** bookings.itinerary has no dead-letter topic: the booking system is the source of truth to fix. */
    private void reject(String reason) {
        log.warn("Skipping booking update at {}: {}", context.recordMetadata().map(Object::toString).orElse("?"), reason);
        metrics.booking("invalid");
        metrics.rejected(Topics.BOOKINGS_ITINERARY, "invalid");
    }
}
