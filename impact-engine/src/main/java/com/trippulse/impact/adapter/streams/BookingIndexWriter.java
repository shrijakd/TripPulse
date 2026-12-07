package com.trippulse.impact.adapter.streams;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.domain.booking.Booking;
import com.trippulse.impact.adapter.avro.AvroMapping;
import com.trippulse.impact.adapter.streams.state.EpisodeState;
import com.trippulse.impact.application.ImpactAssessmentService;
import com.trippulse.impact.domain.AlertEpisode;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.KeyValue;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueIterator;
import org.apache.kafka.streams.state.KeyValueStore;

/**
 * Step 2 of the index: runs on the repartitioned index updates, on the same task as the
 * {@code disruptions.raw} partition for the same impact key.
 *
 * <p>Writes the index, then closes the gap a plain stream-table join leaves: a booking that
 * arrives (or changes) <i>while</i> a disruption is in effect is assessed against it here. Without
 * this, a trip booked during an airport closure would never be flagged, because the closure alert
 * came before the booking.
 */
final class BookingIndexWriter implements Processor<String, BookingItinerary, String, ImpactedBooking> {

    private static final StringSerializer KEYS = (StringSerializer) Serdes.String().serializer();

    private final ImpactAssessmentService service;
    private ProcessorContext<String, ImpactedBooking> context;
    private KeyValueStore<String, BookingItinerary> index;
    private KeyValueStore<String, EpisodeState> episodes;

    BookingIndexWriter(ImpactAssessmentService service) {
        this.service = service;
    }

    @Override
    public void init(ProcessorContext<String, ImpactedBooking> context) {
        this.context = context;
        this.index = context.getStateStore(StoreNames.BOOKING_INDEX);
        this.episodes = context.getStateStore(StoreNames.ALERT_EPISODES);
    }

    @Override
    public void process(Record<String, BookingItinerary> record) {
        String key = record.key();
        BookingItinerary itinerary = record.value();
        if (itinerary == null) {
            index.delete(key);
            return;
        }
        BookingItinerary indexed = index.get(key);
        if (indexed != null && indexed.getVersion() >= itinerary.getVersion()) {
            return;
        }
        index.put(key, itinerary);

        Booking booking = AvroMapping.toDomain(itinerary);   // validated by BookingIndexer
        try (KeyValueIterator<String, EpisodeState> it =
                     episodes.prefixScan(StateKeys.prefix(StateKeys.impactKeyOf(key)), KEYS)) {
            while (it.hasNext()) {
                KeyValue<String, EpisodeState> entry = it.next();
                AlertEpisode episode = entry.value.toDomain();
                if (service.isInEffect(episode)) {
                    service.assess(episode, booking)
                            .ifPresent(impact -> context.forward(ImpactRecords.of(impact, record.timestamp())));
                }
            }
        }
    }
}
