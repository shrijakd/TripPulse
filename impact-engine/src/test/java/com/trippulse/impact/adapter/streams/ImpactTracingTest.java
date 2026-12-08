package com.trippulse.impact.adapter.streams;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.contracts.Topics;
import com.trippulse.domain.impact.ImpactAnalyzer;
import com.trippulse.impact.MutableClock;
import com.trippulse.impact.RecordingMetrics;
import com.trippulse.impact.application.ImpactAssessmentService;
import com.trippulse.impact.domain.DeduplicationPolicy;
import com.trippulse.observability.test.TestTracing;
import io.confluent.kafka.schemaregistry.testutil.MockSchemaRegistry;
import io.confluent.kafka.streams.serdes.avro.SpecificAvroSerde;
import io.opentelemetry.sdk.trace.data.SpanData;
import org.apache.avro.specific.SpecificRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.TestOutputTopic;
import org.apache.kafka.streams.TopologyTestDriver;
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

import static com.trippulse.impact.TestData.BA0548;
import static com.trippulse.impact.TestData.T0;
import static com.trippulse.impact.TestData.at;
import static com.trippulse.impact.TestData.closure;
import static com.trippulse.impact.TestData.delay;
import static com.trippulse.impact.TestData.hours;
import static com.trippulse.impact.TestData.romeTrip;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Kafka Streams builds its output records itself, so Spring cannot carry trace context through the
 * impact engine. These tests drive the real topology with a real tracer and check that a trace
 * started at ingestion reaches {@code bookings.impacted}, through a span of the impact engine's own.
 */
class ImpactTracingTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String INGESTION_SPAN = "00f067aa0ba902b7";
    private static final Duration MIN_30 = Duration.ofMinutes(30);

    @TempDir
    Path stateDir;

    private final String registryScope = "impact-tracing-" + UUID.randomUUID();
    private final MutableClock clock = new MutableClock(T0);
    private final TestTracing tracing = new TestTracing();

    private TopologyTestDriver driver;
    private TestInputTopic<String, BookingItinerary> bookings;
    private TestInputTopic<String, DisruptionEvent> alerts;
    private TestOutputTopic<String, ImpactedBooking> impacts;

    @BeforeEach
    void start() {
        Map<String, Object> registry = Map.of("schema.registry.url", "mock://" + registryScope);
        SpecificAvroSerde<DisruptionEvent> disruptionSerde = serde(registry);
        SpecificAvroSerde<BookingItinerary> bookingSerde = serde(registry);
        SpecificAvroSerde<ImpactedBooking> impactSerde = serde(registry);
        RecordingMetrics metrics = new RecordingMetrics();
        ImpactAssessmentService service = new ImpactAssessmentService(
                new DeduplicationPolicy(MIN_30, MIN_30, MIN_30), new ImpactAnalyzer(), clock, metrics);
        ImpactTopology topology = new ImpactTopology(service, metrics,
                new ImpactTopology.TopologySerdes(disruptionSerde, bookingSerde, impactSerde), 12,
                Duration.ofMinutes(5), tracing.traceHeaders());

        Properties props = new Properties();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, "impact-tracing-test-" + UUID.randomUUID());
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "unused:9092");
        props.put(StreamsConfig.STATE_DIR_CONFIG, stateDir.toString());
        props.put(StreamsConfig.PROCESSING_GUARANTEE_CONFIG, StreamsConfig.EXACTLY_ONCE_V2);
        driver = new TopologyTestDriver(topology.build(), props, T0);

        bookings = driver.createInputTopic(Topics.BOOKINGS_ITINERARY, new StringSerializer(), bookingSerde.serializer());
        alerts = driver.createInputTopic(Topics.DISRUPTIONS_RAW, new StringSerializer(), disruptionSerde.serializer());
        impacts = driver.createOutputTopic(Topics.BOOKINGS_IMPACTED, new StringDeserializer(), impactSerde.deserializer());
    }

    @AfterEach
    void stop() {
        driver.close();
        MockSchemaRegistry.dropScope(registryScope);
        tracing.close();
    }

    private static <T extends SpecificRecord> SpecificAvroSerde<T> serde(Map<String, Object> config) {
        SpecificAvroSerde<T> serde = new SpecificAvroSerde<>();
        serde.configure(config, false);
        return serde;
    }

    private static RecordHeaders traced(String spanId) {
        RecordHeaders headers = new RecordHeaders();
        headers.add("traceparent", TestTracing.traceparent(TRACE_ID, spanId).getBytes(StandardCharsets.UTF_8));
        return headers;
    }

    private static String header(TestRecord<?, ?> record, String name) {
        Header h = record.headers().lastHeader(name);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }

    private SpanData span(String name) {
        return tracing.finishedSpans().stream().filter(s -> s.getName().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void anImpactContinuesTheAlertsTraceThroughTheImpactEnginesOwnSpan() {
        bookings.pipeInput(new TestRecord<>("BK-1", romeTrip("BK-1", 1), T0));
        bookings.pipeInput(new TestRecord<>("BK-2", romeTrip("BK-2", 1), T0));
        DisruptionEvent alert = delay("d1", BA0548, 180, T0);
        alerts.pipeInput(new TestRecord<>(alert.getScope().getKey(), alert, traced(INGESTION_SPAN), alert.getIngestedAt()));

        List<TestRecord<String, ImpactedBooking>> out = impacts.readRecordsToList();
        assertThat(out).hasSize(2);

        SpanData assess = span("impact assess");
        assertThat(assess.getTraceId()).isEqualTo(TRACE_ID);
        assertThat(assess.getParentSpanId()).as("child of the ingestion send").isEqualTo(INGESTION_SPAN);
        assertThat(assess.getAttributes().asMap().toString()).contains("impacts=2", "impact_key=" + BA0548);
        assertThat(out).allSatisfy(record -> assertThat(header(record, "traceparent"))
                .as("the next hop's parent is the impact engine's span")
                .isEqualTo(TestTracing.traceparent(TRACE_ID, assess.getSpanId())));
    }

    @Test
    void anAlertWithoutTraceContextStartsANewTraceAndStillTracesItsImpacts() {
        bookings.pipeInput(new TestRecord<>("BK-1", romeTrip("BK-1", 1), T0));
        DisruptionEvent alert = delay("d1", BA0548, 180, T0);
        alerts.pipeInput(new TestRecord<>(alert.getScope().getKey(), alert, new RecordHeaders(), alert.getIngestedAt()));

        TestRecord<String, ImpactedBooking> impact = impacts.readRecord();
        SpanData assess = span("impact assess");
        assertThat(assess.getParentSpanContext().isValid()).isFalse();
        assertThat(header(impact, "traceparent")).contains(assess.getTraceId());
    }

    @Test
    void aTripBookedDuringAClosureContinuesTheBookingsTrace() {
        DisruptionEvent alert = closure("c1", at(hours(1)), at(hours(7)), T0);
        alerts.pipeInput(new TestRecord<>(alert.getScope().getKey(), alert, new RecordHeaders(), alert.getIngestedAt()));
        clock.set(T0.plus(MIN_30));

        String bookingSpan = "b7ad6b7169203331";
        Instant bookedAt = T0.plus(MIN_30);
        bookings.pipeInput(new TestRecord<>("BK-1", romeTrip("BK-1", 1), traced(bookingSpan), bookedAt));

        TestRecord<String, ImpactedBooking> impact = impacts.readRecord();
        SpanData late = span("impact assess late booking");
        assertThat(late.getTraceId()).isEqualTo(TRACE_ID);
        assertThat(late.getParentSpanId()).as("through the repartition topic").isEqualTo(bookingSpan);
        assertThat(header(impact, "traceparent")).isEqualTo(TestTracing.traceparent(TRACE_ID, late.getSpanId()));
    }

    @Test
    void aRedeliveredAlertIsStillVisibleAsASpanThatProducedNothing() {
        bookings.pipeInput(new TestRecord<>("BK-1", romeTrip("BK-1", 1), T0));
        DisruptionEvent alert = delay("d1", BA0548, 180, T0);
        alerts.pipeInput(new TestRecord<>(alert.getScope().getKey(), alert, traced(INGESTION_SPAN), alert.getIngestedAt()));
        alerts.pipeInput(new TestRecord<>(alert.getScope().getKey(), alert, traced("1111111111111111"), alert.getIngestedAt()));

        assertThat(impacts.readRecordsToList()).hasSize(1);
        assertThat(tracing.finishedSpans()).filteredOn(s -> s.getName().equals("impact assess")).hasSize(2)
                .last().satisfies(s -> assertThat(s.getAttributes().asMap().toString()).contains("decision=replayed"));
    }
}
