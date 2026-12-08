package com.trippulse.impact.adapter.streams;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.contracts.Topics;
import com.trippulse.impact.adapter.streams.state.BookingKeysState;
import com.trippulse.impact.adapter.streams.state.EpisodeState;
import com.trippulse.impact.adapter.streams.state.JsonStateSerde;
import com.trippulse.impact.application.ImpactAssessmentService;
import com.trippulse.impact.application.port.out.ImpactMetrics;
import com.trippulse.observability.TraceHeaders;
import org.apache.kafka.common.serialization.Serde;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.Topology;
import org.apache.kafka.streams.kstream.Branched;
import org.apache.kafka.streams.kstream.Consumed;
import org.apache.kafka.streams.kstream.KStream;
import org.apache.kafka.streams.kstream.Named;
import org.apache.kafka.streams.kstream.Produced;
import org.apache.kafka.streams.kstream.Repartitioned;
import org.apache.kafka.streams.state.Stores;

import java.time.Duration;
import java.util.Map;

/**
 * The impact engine's topology. Two sub-topologies:
 *
 * <pre>
 *  (1) bookings.itinerary ──► BookingIndexer ──► repartition "booking-index"
 *        key bookingId          [booking-versions]   key impactKey\0bookingId,
 *                                                     partitioned by impactKey only
 *
 *  (2) repartition "booking-index" ──► BookingIndexWriter ──┐
 *                                    [booking-index]        │
 *                                    [alert-episodes]       ├──► bookings.impacted
 *      disruptions.raw ──► DisruptionParser ─┬► DisruptionAssessor ┘   key bookingId
 *        key impactKey                       │  [alert-episodes] [booking-index]
 *                                            └► (invalid) disruptions.raw.DLT
 * </pre>
 *
 * Sub-topology 2 reads two topics with the same partition count, partitioned by the same key, and
 * its processors share two stores. So the alert and the bookings for one impact key always meet
 * in one task, with no remote lookups. With {@code exactly_once_v2}, a store update and the
 * records it produces commit atomically, or not at all.
 */
public final class ImpactTopology {

    public record TopologySerdes(Serde<DisruptionEvent> disruptions,
                                 Serde<BookingItinerary> bookings,
                                 Serde<ImpactedBooking> impacts) {
    }

    private final ImpactAssessmentService service;
    private final ImpactMetrics metrics;
    private final TopologySerdes serdes;
    private final int partitions;
    private final Duration purgeInterval;
    private final TraceHeaders tracing;

    public ImpactTopology(ImpactAssessmentService service, ImpactMetrics metrics, TopologySerdes serdes,
                          int partitions, Duration purgeInterval, TraceHeaders tracing) {
        this.service = service;
        this.metrics = metrics;
        this.serdes = serdes;
        this.partitions = partitions;
        this.purgeInterval = purgeInterval;
        this.tracing = tracing;
    }

    /** Without tracing (topology tests). */
    public ImpactTopology(ImpactAssessmentService service, ImpactMetrics metrics, TopologySerdes serdes,
                          int partitions, Duration purgeInterval) {
        this(service, metrics, serdes, partitions, purgeInterval, TraceHeaders.noop());
    }

    /** Builds a standalone topology (tests). */
    public Topology build() {
        StreamsBuilder builder = new StreamsBuilder();
        addTo(builder);
        return builder.build();
    }

    public void addTo(StreamsBuilder builder) {
        Serde<String> keys = Serdes.String();

        builder.addStateStore(Stores.keyValueStoreBuilder(
                Stores.persistentKeyValueStore(StoreNames.BOOKING_VERSIONS), keys, new JsonStateSerde<>(BookingKeysState.class)));
        builder.addStateStore(Stores.keyValueStoreBuilder(
                Stores.persistentKeyValueStore(StoreNames.BOOKING_INDEX), keys, serdes.bookings()));
        builder.addStateStore(Stores.keyValueStoreBuilder(
                Stores.persistentKeyValueStore(StoreNames.ALERT_EPISODES), keys, new JsonStateSerde<>(EpisodeState.class)));

        // (1) + (2a): bookings -> index -> late-booking assessment
        builder.stream(Topics.BOOKINGS_ITINERARY, Consumed.with(keys, serdes.bookings()).withName("bookings-source"))
                .process(() -> new BookingIndexer(metrics), Named.as("booking-indexer"), StoreNames.BOOKING_VERSIONS)
                .repartition(Repartitioned.<String, BookingItinerary>as(StoreNames.BOOKING_INDEX_REPARTITION)
                        .withKeySerde(keys)
                        .withValueSerde(serdes.bookings())
                        .withNumberOfPartitions(partitions)
                        .withStreamPartitioner(new ImpactKeyPartitioner()))
                .process(() -> new BookingIndexWriter(service, tracing), Named.as("booking-index-writer"),
                        StoreNames.BOOKING_INDEX, StoreNames.ALERT_EPISODES)
                .to(Topics.BOOKINGS_IMPACTED, Produced.with(keys, serdes.impacts()).withName("impacts-from-bookings"));

        // (2b): alerts -> validate -> de-duplicate and assess
        Map<String, KStream<String, ParsedDisruption>> alerts = builder
                .stream(Topics.DISRUPTIONS_RAW, Consumed.with(keys, serdes.disruptions()).withName("disruptions-source"))
                .processValues(() -> new DisruptionParser(metrics), Named.as("disruption-parser"))
                .split(Named.as("alerts-"))
                .branch((key, parsed) -> parsed.isValid(), Branched.as("valid"))
                .defaultBranch(Branched.as("invalid"));

        alerts.get("alerts-invalid")
                .mapValues(ParsedDisruption::raw, Named.as("dead-letter-unwrap"))
                .to(Topics.DISRUPTIONS_RAW_DLT, Produced.with(keys, serdes.disruptions()).withName("disruptions-dlt"));

        alerts.get("alerts-valid")
                .process(() -> new DisruptionAssessor(service, purgeInterval, tracing), Named.as("disruption-assessor"),
                        StoreNames.ALERT_EPISODES, StoreNames.BOOKING_INDEX)
                .to(Topics.BOOKINGS_IMPACTED, Produced.with(keys, serdes.impacts()).withName("impacts-from-alerts"));
    }
}
