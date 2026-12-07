package com.trippulse.impact.adapter.streams;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.booking.BookingStatus;
import com.trippulse.avro.common.AlertLevel;
import com.trippulse.avro.common.DisruptionType;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import com.trippulse.domain.impact.ImpactAnalyzer;
import com.trippulse.impact.MutableClock;
import com.trippulse.impact.RecordingMetrics;
import com.trippulse.impact.adapter.streams.state.EpisodeState;
import com.trippulse.impact.application.ImpactAssessmentService;
import com.trippulse.impact.domain.DeduplicationPolicy;
import io.confluent.kafka.schemaregistry.testutil.MockSchemaRegistry;
import io.confluent.kafka.streams.serdes.avro.SpecificAvroSerde;
import org.apache.avro.specific.SpecificRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TestOutputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
import org.apache.kafka.streams.state.KeyValueStore;
import org.apache.kafka.streams.test.TestRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static com.trippulse.impact.TestData.AZ0203;
import static com.trippulse.impact.TestData.BA0548;
import static com.trippulse.impact.TestData.FCO;
import static com.trippulse.impact.TestData.T0;
import static com.trippulse.impact.TestData.alert;
import static com.trippulse.impact.TestData.at;
import static com.trippulse.impact.TestData.booking;
import static com.trippulse.impact.TestData.closure;
import static com.trippulse.impact.TestData.delay;
import static com.trippulse.impact.TestData.hours;
import static com.trippulse.impact.TestData.romeItems;
import static com.trippulse.impact.TestData.romeTrip;
import static com.trippulse.impact.TestData.storm;
import static com.trippulse.impact.TestData.window;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The real topology, driven record by record by {@link TopologyTestDriver}, with an in-memory
 * Schema Registry. Covers both directions of the join, de-duplication, index maintenance and
 * dead-lettering.
 */
class ImpactTopologyTest {

    private static final Duration MIN_30 = Duration.ofMinutes(30);

    @TempDir
    Path stateDir;

    private final String registryScope = "impact-topology-" + UUID.randomUUID();
    private final MutableClock clock = new MutableClock(T0);
    private final RecordingMetrics metrics = new RecordingMetrics();

    private TopologyTestDriver driver;
    private TestInputTopic<String, BookingItinerary> bookings;
    private TestInputTopic<String, DisruptionEvent> alerts;
    private TestOutputTopic<String, ImpactedBooking> impacts;
    private TestOutputTopic<String, DisruptionEvent> deadLetters;

    @BeforeEach
    void start() {
        Map<String, Object> registry = Map.of("schema.registry.url", "mock://" + registryScope);
        SpecificAvroSerde<DisruptionEvent> disruptionSerde = serde(registry);
        SpecificAvroSerde<BookingItinerary> bookingSerde = serde(registry);
        SpecificAvroSerde<ImpactedBooking> impactSerde = serde(registry);

        ImpactAssessmentService service = new ImpactAssessmentService(
                new DeduplicationPolicy(MIN_30, MIN_30, MIN_30), new ImpactAnalyzer(), clock, metrics);
        ImpactTopology topology = new ImpactTopology(service, metrics,
                new ImpactTopology.TopologySerdes(disruptionSerde, bookingSerde, impactSerde), 12, Duration.ofMinutes(5));

        Properties props = new Properties();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, "impact-engine-test-" + UUID.randomUUID());
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "unused:9092");
        props.put(StreamsConfig.STATE_DIR_CONFIG, stateDir.toString());
        props.put(StreamsConfig.PROCESSING_GUARANTEE_CONFIG, StreamsConfig.EXACTLY_ONCE_V2);
        driver = new TopologyTestDriver(topology.build(), props, T0);

        bookings = driver.createInputTopic(Topics.BOOKINGS_ITINERARY, new StringSerializer(), bookingSerde.serializer());
        alerts = driver.createInputTopic(Topics.DISRUPTIONS_RAW, new StringSerializer(), disruptionSerde.serializer());
        impacts = driver.createOutputTopic(Topics.BOOKINGS_IMPACTED, new StringDeserializer(), impactSerde.deserializer());
        deadLetters = driver.createOutputTopic(Topics.DISRUPTIONS_RAW_DLT, new StringDeserializer(), disruptionSerde.deserializer());
    }

    @AfterEach
    void stop() {
        driver.close();
        MockSchemaRegistry.dropScope(registryScope);
    }

    private static <T extends SpecificRecord> SpecificAvroSerde<T> serde(Map<String, Object> config) {
        SpecificAvroSerde<T> serde = new SpecificAvroSerde<>();
        serde.configure(config, false);
        return serde;
    }

    private void book(BookingItinerary b) {
        bookings.pipeInput(b.getBookingId(), b, T0);
    }

    private void send(DisruptionEvent e) {
        alerts.pipeInput(e.getScope().getKey(), e, e.getIngestedAt());
    }

    private static String header(TestRecord<?, ?> record, String name) {
        Header h = record.headers().lastHeader(name);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }

    private static Instant min(int m) {
        return T0.plus(Duration.ofMinutes(m));
    }

    // ---- disruption arrives, bookings already indexed --------------------------------------

    @Test
    void delayedFlightProducesOneScoredImpactPerBookedTrip() {
        book(romeTrip("BK-1", 1));
        book(romeTrip("BK-2", 1));
        book(booking("BK-3", 1, BookingStatus.CONFIRMED, romeItems("AZ0203")));   // a different flight

        send(delay("d1", BA0548, 180, T0));

        List<TestRecord<String, ImpactedBooking>> out = impacts.readRecordsToList();
        assertThat(out).extracting(TestRecord::key).containsExactlyInAnyOrder("BK-1", "BK-2");

        TestRecord<String, ImpactedBooking> record = out.stream().filter(r -> r.key().equals("BK-1")).findFirst().orElseThrow();
        ImpactedBooking impact = record.value();
        assertThat(impact.getDisruptionId()).isEqualTo("d1");
        assertThat(impact.getImpactKey()).isEqualTo(BA0548);
        assertThat(impact.getBookingVersion()).isEqualTo(1);
        assertThat(impact.getAffectedItems()).extracting(a -> a.getItemId() + ":" + a.getImpactKind())
                .containsExactly("F1:DIRECT", "C1:KNOCK_ON", "H1:KNOCK_ON", "T1:KNOCK_ON");
        assertThat(impact.getSeverityScore()).isBetween(1, 100);
        assertThat(impact.getMergedAlertCount()).isEqualTo(1);
        assertThat(impact.getDisruptionIngestedAt()).isEqualTo(T0);
        assertThat(impact.getAssessedAt()).isEqualTo(T0);

        assertThat(header(record, TripPulseHeaders.IDEMPOTENCY_KEY)).isEqualTo(impact.getImpactId());
        assertThat(header(record, TripPulseHeaders.CORRELATION_ID)).isEqualTo("d1");
        assertThat(header(record, TripPulseHeaders.SOURCE_SERVICE)).isEqualTo("impact-engine");
        assertThat(metrics.events).contains("alert FLIGHT_DELAY opened", "latency");
    }

    @Test
    void stormReIssuedFourTimesStillGivesOneImpactPerBooking() {
        book(romeTrip("BK-1", 1));

        for (int i = 0; i < 4; i++) {
            send(storm("w" + i, AlertLevel.HIGH, min(15 * i)));
        }

        List<ImpactedBooking> out = impacts.readValuesToList();
        assertThat(out).hasSize(1);
        assertThat(out.getFirst().getDisruptionType()).isEqualTo(DisruptionType.SEVERE_WEATHER);
        assertThat(metrics.count("alert SEVERE_WEATHER opened")).isEqualTo(1);
        assertThat(metrics.count("alert SEVERE_WEATHER merged")).isEqualTo(3);
        assertThat(episodeState(FCO, "SEVERE_WEATHER").alertCount()).isEqualTo(4);
    }

    @Test
    void stormAndClosureOnTheSameAirportAreSeparateEpisodes() {
        book(romeTrip("BK-1", 1));

        send(storm("w1", AlertLevel.HIGH, T0));
        send(closure("c1", at(hours(1)), at(hours(7)), min(5)));
        send(closure("c2", at(hours(1)), at(hours(7)), min(25)));

        assertThat(impacts.readValuesToList()).extracting(ImpactedBooking::getDisruptionType)
                .containsExactly(DisruptionType.SEVERE_WEATHER, DisruptionType.AIRPORT_CLOSURE);
    }

    @Test
    void cascadingDelayIsReassessedOnEachMaterialSlip() {
        book(romeTrip("BK-1", 1));

        send(delay("d1", BA0548, 45, T0));
        send(delay("d2", BA0548, 55, min(5)));          // +10 min: merged
        send(delay("d3", BA0548, 120, min(10)));        // +75 min: escalation
        send(delay("d4", BA0548, 210, min(20)));        // +90 min: escalation

        List<TestRecord<String, ImpactedBooking>> out = impacts.readRecordsToList();
        assertThat(out).extracting(r -> r.value().getDisruptionId()).containsExactly("d1", "d3", "d4");
        assertThat(out).extracting(r -> r.value().getImpactId()).doesNotHaveDuplicates();
        assertThat(out).extracting(r -> r.value().getMergedAlertCount()).containsExactly(1, 3, 4);
        assertThat(out).extracting(r -> header(r, TripPulseHeaders.CORRELATION_ID)).containsOnly("d1");
        // 45 min late: coach and hotel check-in at risk; 3h30 late: the evening tour too
        assertThat(out.getFirst().value().getAffectedItems()).extracting(a -> a.getItemId())
                .containsExactly("F1", "C1", "H1");
        assertThat(out.getLast().value().getAffectedItems()).extracting(a -> a.getItemId())
                .containsExactly("F1", "C1", "H1", "T1");
    }

    @Test
    void redeliveredAlertIsIgnored() {
        book(romeTrip("BK-1", 1));
        DisruptionEvent alert = delay("d1", BA0548, 180, T0);

        send(alert);
        send(alert);

        assertThat(impacts.readValuesToList()).hasSize(1);
        assertThat(metrics.events).contains("alert FLIGHT_DELAY replayed");
    }

    @Test
    void sameDisruptionAfterAQuietHourIsANewEpisode() {
        book(romeTrip("BK-1", 1));

        send(delay("d1", BA0548, 180, T0));
        send(delay("d2", BA0548, 180, min(61)));

        List<TestRecord<String, ImpactedBooking>> out = impacts.readRecordsToList();
        assertThat(out).extracting(r -> header(r, TripPulseHeaders.CORRELATION_ID)).containsExactly("d1", "d2");
    }

    // ---- booking arrives, disruption already known -----------------------------------------

    @Test
    void tripBookedDuringAnAirportClosureIsFlaggedImmediately() {
        send(closure("c1", at(hours(1)), at(hours(7)), T0));
        assertThat(impacts.isEmpty()).as("nothing booked yet").isTrue();

        clock.set(min(30));
        book(romeTrip("BK-1", 1));

        TestRecord<String, ImpactedBooking> record = impacts.readRecord();
        assertThat(record.key()).isEqualTo("BK-1");
        assertThat(record.value().getDisruptionType()).isEqualTo(DisruptionType.AIRPORT_CLOSURE);
        assertThat(record.value().getAffectedItems().getFirst().getItemId()).isEqualTo("F1");
        assertThat(header(record, TripPulseHeaders.CORRELATION_ID)).isEqualTo("c1");
        assertThat(impacts.isEmpty()).as("indexed under several keys, assessed once").isTrue();
    }

    @Test
    void bothPathsGiveTheSameImpactIdForTheSameFacts() {
        send(closure("c1", at(hours(1)), at(hours(7)), T0));
        book(romeTrip("BK-1", 1));
        String viaBooking = impacts.readValue().getImpactId();

        // A second instance of the facts: booking first, then the same closure on a fresh topology.
        stop();
        start();
        book(romeTrip("BK-1", 1));
        send(closure("c1", at(hours(1)), at(hours(7)), T0));

        assertThat(impacts.readValue().getImpactId()).isEqualTo(viaBooking);
    }

    @Test
    void tripBookedAfterTheDisruptionEndedIsNotFlagged() {
        send(closure("c1", at(hours(1)), at(hours(7)), T0));
        clock.set(at(hours(8)));

        book(romeTrip("BK-1", 1));

        assertThat(impacts.isEmpty()).isTrue();
    }

    // ---- index maintenance ------------------------------------------------------------------

    @Test
    void olderBookingVersionArrivingLateIsIgnored() {
        book(romeTrip("BK-1", 2));
        book(romeTrip("BK-1", 1));

        send(delay("d1", BA0548, 180, T0));

        assertThat(impacts.readValuesToList()).extracting(ImpactedBooking::getBookingVersion).containsExactly(2L);
        assertThat(metrics.events).contains("booking stale");
    }

    @Test
    void flightRemovedFromTheTripIsNoLongerWatched() {
        book(romeTrip("BK-1", 1));
        book(booking("BK-1", 2, BookingStatus.CONFIRMED, romeItems("AZ0203")));   // rebooked onto AZ0203

        send(delay("d1", BA0548, 180, T0));
        assertThat(impacts.isEmpty()).isTrue();

        send(delay("d2", AZ0203, 180, T0));
        assertThat(impacts.readValue().getBookingVersion()).isEqualTo(2);
    }

    @Test
    void cancelledOrDeletedTripsAreNotDisrupted() {
        book(romeTrip("BK-1", 1));
        book(romeTrip("BK-2", 1));
        book(booking("BK-1", 2, BookingStatus.CANCELLED, romeItems("BA0548")));
        bookings.pipeInput("BK-2", null, T0);

        send(delay("d1", BA0548, 180, T0));

        assertThat(impacts.isEmpty()).isTrue();
        assertThat(indexSize()).isZero();
    }

    @Test
    void invalidBookingIsSkippedWithoutStoppingTheEngine() {
        BookingItinerary bad = booking("BK-1", 1, BookingStatus.CONFIRMED,
                List.of(com.trippulse.impact.TestData.flight("F1", "NOT A FLIGHT", "LHR", "FCO", T0, hours(2))));
        book(bad);
        bookings.pipeInput("BK-OTHER", romeTrip("BK-2", 1), T0);   // key does not match the payload
        book(romeTrip("BK-3", 1));

        send(delay("d1", BA0548, 180, T0));

        assertThat(impacts.readKeyValuesToList()).extracting(kv -> kv.key).containsExactly("BK-3");
        assertThat(metrics.count("booking invalid")).isEqualTo(2);
    }

    // ---- dead letters and housekeeping ----------------------------------------------------

    @Test
    void alertsTheDomainRejectsGoToTheDeadLetterTopicWithAReason() {
        book(romeTrip("BK-1", 1));
        DisruptionEvent unknownType = alert("u1", DisruptionType.UNKNOWN, com.trippulse.avro.disruption.ScopeType.FLIGHT,
                BA0548, AlertLevel.HIGH, window(T0, hours(1)), 0, T0);
        DisruptionEvent wronglyKeyed = delay("k1", BA0548, 180, T0);

        alerts.pipeInput(new TestRecord<>(BA0548, unknownType,
                new RecordHeaders().add(TripPulseHeaders.CORRELATION_ID, "trace-1".getBytes(StandardCharsets.UTF_8)), T0));
        alerts.pipeInput("LOC:LHR", wronglyKeyed, T0);

        List<TestRecord<String, DisruptionEvent>> dead = deadLetters.readRecordsToList();
        assertThat(dead).extracting(r -> r.value().getEventId()).containsExactly("u1", "k1");
        assertThat(header(dead.get(0), TripPulseHeaders.DLT_REASON)).isEqualTo("unsupported disruption type UNKNOWN");
        assertThat(header(dead.get(0), TripPulseHeaders.CORRELATION_ID)).as("original headers kept").isEqualTo("trace-1");
        assertThat(header(dead.get(1), TripPulseHeaders.DLT_REASON)).contains("does not match scope");
        assertThat(impacts.isEmpty()).isTrue();
        assertThat(metrics.count("rejected disruptions.raw")).isEqualTo(2);
    }

    @Test
    void expiredEpisodesArePurgedOnASchedule() {
        send(closure("c1", at(hours(1)), at(hours(7)), T0));
        send(delay("d1", BA0548, 45, T0));
        assertThat(episodeCount()).isEqualTo(2);

        clock.set(at(hours(5)));                         // delay quiet and over; closure still in effect
        driver.advanceWallClockTime(Duration.ofMinutes(6));
        assertThat(episodeCount()).isEqualTo(1);

        clock.set(at(hours(7)));
        driver.advanceWallClockTime(Duration.ofMinutes(6));
        assertThat(episodeCount()).isZero();
    }

    private EpisodeState episodeState(String impactKey, String type) {
        KeyValueStore<String, EpisodeState> store = driver.getKeyValueStore(StoreNames.ALERT_EPISODES);
        return store.get(impactKey + StateKeys.SEPARATOR + type);
    }

    private long episodeCount() {
        KeyValueStore<String, EpisodeState> store = driver.getKeyValueStore(StoreNames.ALERT_EPISODES);
        return countAll(store);
    }

    private long indexSize() {
        KeyValueStore<String, BookingItinerary> store = driver.getKeyValueStore(StoreNames.BOOKING_INDEX);
        return countAll(store);
    }

    private static <V> long countAll(KeyValueStore<String, V> store) {
        long n = 0;
        try (var it = store.all()) {
            while (it.hasNext()) {
                it.next();
                n++;
            }
        }
        return n;
    }
}
