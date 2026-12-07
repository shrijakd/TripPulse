package com.trippulse.impact.adapter.streams;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.impact.adapter.streams.state.EpisodeState;
import com.trippulse.impact.application.port.in.ImpactStateQuery;
import com.trippulse.impact.domain.AlertEpisode;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.KeyValue;
import org.apache.kafka.streams.StoreQueryParameters;
import org.apache.kafka.streams.errors.InvalidStateStoreException;
import org.apache.kafka.streams.state.KeyValueIterator;
import org.apache.kafka.streams.state.QueryableStoreTypes;
import org.apache.kafka.streams.state.ReadOnlyKeyValueStore;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;

/**
 * {@link ImpactStateQuery} over Kafka Streams interactive queries (this instance's stores).
 *
 * <p>Throws {@link InvalidStateStoreException} while the stores are not queryable (starting up,
 * rebalancing); the web layer turns that into 503.
 */
public final class StreamsStateQuery implements ImpactStateQuery {

    private static final StringSerializer KEYS = (StringSerializer) Serdes.String().serializer();

    private final Supplier<KafkaStreams> streams;

    public StreamsStateQuery(Supplier<KafkaStreams> streams) {
        this.streams = streams;
    }

    @Override
    public List<AlertEpisode> episodes() {
        List<AlertEpisode> result = new ArrayList<>();
        try (KeyValueIterator<String, EpisodeState> it = this.<EpisodeState>store(StoreNames.ALERT_EPISODES).all()) {
            it.forEachRemaining(kv -> result.add(kv.value.toDomain()));
        }
        result.sort(Comparator.comparing(AlertEpisode::lastSeenAt).reversed());
        return result;
    }

    @Override
    public IndexedBookings bookingsUnder(String impactKey, int limit) {
        long total = 0;
        List<String> ids = new ArrayList<>();
        try (KeyValueIterator<String, BookingItinerary> it =
                     this.<BookingItinerary>store(StoreNames.BOOKING_INDEX).prefixScan(StateKeys.prefix(impactKey), KEYS)) {
            while (it.hasNext()) {
                KeyValue<String, BookingItinerary> kv = it.next();
                if (ids.size() < limit) {
                    ids.add(StateKeys.suffixOf(kv.key));
                }
                total++;
            }
        }
        return new IndexedBookings(impactKey, total, ids);
    }

    private <V> ReadOnlyKeyValueStore<String, V> store(String name) {
        KafkaStreams kafkaStreams = streams.get();
        if (kafkaStreams == null) {
            throw new InvalidStateStoreException("Kafka Streams is not started");
        }
        return kafkaStreams.store(StoreQueryParameters.fromNameAndType(name, QueryableStoreTypes.<String, V>keyValueStore()));
    }
}
