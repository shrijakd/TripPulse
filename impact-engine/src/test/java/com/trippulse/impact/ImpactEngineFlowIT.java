package com.trippulse.impact;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.booking.BookingStatus;
import com.trippulse.avro.common.AlertLevel;
import com.trippulse.avro.common.DisruptionType;
import com.trippulse.avro.common.ItemType;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.disruption.ScopeType;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import io.confluent.kafka.serializers.KafkaAvroDeserializer;
import io.confluent.kafka.serializers.KafkaAvroSerializer;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.Deserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.function.Predicate;

import static com.trippulse.impact.TestData.BA0548;
import static com.trippulse.impact.TestData.T0;
import static com.trippulse.impact.TestData.booking;
import static com.trippulse.impact.TestData.delay;
import static com.trippulse.impact.TestData.flight;
import static com.trippulse.impact.TestData.item;
import static com.trippulse.impact.TestData.romeItems;
import static com.trippulse.impact.TestData.romeTrip;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The engine against a real broker and Schema Registry, with exactly-once processing on and
 * output read with {@code read_committed}. Proves the pieces the topology test cannot: real
 * repartitioning through the custom partitioner, co-partitioned tasks, transactions, the
 * dead-letter path for undeserialisable bytes, and the Spring wiring.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.context.annotation.Import(com.trippulse.security.test.TestJwts.Decoder.class)
class ImpactEngineFlowIT {

    static final int PARTITIONS = 4;
    static final Network NETWORK = Network.newNetwork();

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.2")
            .withNetwork(NETWORK)
            .withListener("kafka:19092")
            .withEnv("KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR", "1")
            .withEnv("KAFKA_TRANSACTION_STATE_LOG_MIN_ISR", "1");

    @Container
    static final GenericContainer<?> SCHEMA_REGISTRY = new GenericContainer<>("confluentinc/cp-schema-registry:7.9.11")
            .withNetwork(NETWORK)
            .withExposedPorts(8081)
            .withEnv("SCHEMA_REGISTRY_HOST_NAME", "schema-registry")
            .withEnv("SCHEMA_REGISTRY_LISTENERS", "http://0.0.0.0:8081")
            .withEnv("SCHEMA_REGISTRY_KAFKASTORE_BOOTSTRAP_SERVERS", "PLAINTEXT://kafka:19092")
            .withEnv("SCHEMA_REGISTRY_KAFKASTORE_TOPIC_REPLICATION_FACTOR", "1")
            .waitingFor(Wait.forHttp("/subjects").forStatusCode(200).withStartupTimeout(Duration.ofMinutes(2)))
            .dependsOn(KAFKA);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.kafka.streams.properties.schema.registry.url", ImpactEngineFlowIT::registryUrl);
        registry.add("spring.kafka.streams.state-dir",
                () -> Path.of(System.getProperty("java.io.tmpdir"), "impact-it-" + UUID.randomUUID()).toString());
        registry.add("trippulse.impact.partitions", () -> PARTITIONS);
    }

    static String registryUrl() {
        return "http://" + SCHEMA_REGISTRY.getHost() + ":" + SCHEMA_REGISTRY.getMappedPort(8081);
    }

    /** Topics must exist before the context starts: the engine verifies co-partitioning at startup. */
    @BeforeAll
    static void createTopics() throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic(Topics.DISRUPTIONS_RAW, PARTITIONS, (short) 1),
                    new NewTopic(Topics.BOOKINGS_ITINERARY, PARTITIONS, (short) 1)
                            .configs(Map.of(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_COMPACT)),
                    new NewTopic(Topics.BOOKINGS_IMPACTED, PARTITIONS, (short) 1),
                    new NewTopic(Topics.DISRUPTIONS_RAW_DLT, 1, (short) 1))).all().get();
        }
    }

    @Autowired
    TestRestTemplate http;

    /** The API needs a token: these tests call it as an agent. */
    @org.junit.jupiter.api.BeforeEach
    void authenticate() {
        com.trippulse.security.test.TestJwts.actAs(http, com.trippulse.security.test.TestJwts.agent());
    }

    // ---- tests ----------------------------------------------------------------------------

    @Test
    void reIssuedAndEscalatedDelayIsPublishedOncePerRevisionExactlyOnce() {
        send(Topics.BOOKINGS_ITINERARY, "BK-1", romeTrip("BK-1", 1));
        send(Topics.BOOKINGS_ITINERARY, "BK-2", booking("BK-2", 1, BookingStatus.CONFIRMED, romeItems("AZ0203")));
        awaitIndexed(BA0548, 1);

        send(Topics.DISRUPTIONS_RAW, BA0548, delay("it-d1", BA0548, 180, T0));
        send(Topics.DISRUPTIONS_RAW, BA0548, delay("it-d2", BA0548, 185, T0.plusSeconds(300)));   // re-issue
        send(Topics.DISRUPTIONS_RAW, BA0548, delay("it-d1", BA0548, 180, T0));                    // redelivery
        send(Topics.DISRUPTIONS_RAW, BA0548, delay("it-d3", BA0548, 300, T0.plusSeconds(600)));   // escalation

        List<ConsumerRecord<String, ImpactedBooking>> impacts =
                readCommitted(Topics.BOOKINGS_IMPACTED, avro(), 2, r -> List.of("BK-1", "BK-2").contains(r.key()));

        assertThat(impacts).extracting(ConsumerRecord::key).containsOnly("BK-1");
        assertThat(impacts).extracting(r -> r.value().getDisruptionId()).containsExactly("it-d1", "it-d3");
        assertThat(impacts).extracting(r -> r.value().getMergedAlertCount()).containsExactly(1, 3);
        assertThat(impacts).allSatisfy(r -> {
            assertThat(header(r, TripPulseHeaders.IDEMPOTENCY_KEY)).isEqualTo(r.value().getImpactId());
            assertThat(header(r, TripPulseHeaders.CORRELATION_ID)).isEqualTo("it-d1");
        });
    }

    @Test
    void tripBookedDuringAClosureIsFlaggedThroughTheRealIndex() {
        // Real "now", because whether a closure is still in effect is decided by the wall clock.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        String flightNumber = "LH1754";
        String flightKey = "FLT:" + flightNumber + ":" + now.plus(Duration.ofHours(1)).atZone(ZoneOffset.UTC).toLocalDate();
        send(Topics.DISRUPTIONS_RAW, "LOC:ATH", TestData.alert("it-c1", DisruptionType.AIRPORT_CLOSURE, ScopeType.LOCATION,
                "LOC:ATH", AlertLevel.CRITICAL, TestData.window(now, Duration.ofHours(6)), 0, now));
        await().atMost(Duration.ofSeconds(60)).until(() -> episodesContain("it-c1"));

        BookingItinerary athens = booking("BK-ATH", 1, BookingStatus.CONFIRMED, List.of(
                flight("F1", flightNumber, "FRA", "ATH", now.plus(Duration.ofHours(1)), Duration.ofHours(3)),
                item("T1", ItemType.TOUR, "TOUR-ATH-ACROPOLIS", "Acropolis", "ATH",
                        now.plus(Duration.ofHours(5)), Duration.ofHours(2))));
        send(Topics.BOOKINGS_ITINERARY, "BK-ATH", athens);

        List<ConsumerRecord<String, ImpactedBooking>> impacts =
                readCommitted(Topics.BOOKINGS_IMPACTED, avro(), 1, r -> r.key().equals("BK-ATH"));
        assertThat(impacts).singleElement().satisfies(r -> {
            assertThat(r.value().getDisruptionType()).isEqualTo(DisruptionType.AIRPORT_CLOSURE);
            assertThat(r.value().getAffectedItems()).extracting(a -> a.getItemId()).contains("F1");
            assertThat(header(r, TripPulseHeaders.CORRELATION_ID)).isEqualTo("it-c1");
        });
        assertThat(indexed(flightKey)).isEqualTo(1);
    }

    @Test
    void undeserialisableAlertIsDeadLetteredAndTheEngineKeepsGoing() {
        sendRaw(Topics.DISRUPTIONS_RAW, "LOC:XXX", "not avro".getBytes(StandardCharsets.UTF_8));

        List<ConsumerRecord<String, byte[]>> dead =
                readCommitted(Topics.DISRUPTIONS_RAW_DLT, new ByteArrayDeserializer(), 1, r -> r.key().equals("LOC:XXX"));

        assertThat(dead).singleElement().satisfies(r -> {
            assertThat(new String(r.value(), StandardCharsets.UTF_8)).isEqualTo("not avro");
            assertThat(header(r, TripPulseHeaders.DLT_REASON)).contains("SerializationException");
        });
        ResponseEntity<String> health = http.getForEntity("/actuator/health/readiness", String.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).contains("\"kafkaStreams\"").contains("RUNNING");
    }

    // ---- helpers --------------------------------------------------------------------------

    private void awaitIndexed(String impactKey, long expected) {
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(500))
                .until(() -> indexed(impactKey) == expected);
    }

    private long indexed(String impactKey) {
        ResponseEntity<Map> r = http.getForEntity("/api/v1/impact/index/" + impactKey, Map.class);
        return r.getStatusCode().is2xxSuccessful() ? ((Number) r.getBody().get("total")).longValue() : -1;
    }

    private boolean episodesContain(String episodeId) {
        ResponseEntity<String> r = http.getForEntity("/api/v1/impact/episodes", String.class);
        return r.getStatusCode().is2xxSuccessful() && r.getBody().contains(episodeId);
    }

    private static void send(String topic, String key, Object value) {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        KafkaAvroSerializer serializer = new KafkaAvroSerializer();
        serializer.configure(Map.of("schema.registry.url", registryUrl()), false);
        try (KafkaProducer<String, Object> producer = new KafkaProducer<>(props, new StringSerializer(), serializer)) {
            producer.send(new ProducerRecord<>(topic, key, value)).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void sendRaw(String topic, String key, byte[] value) {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        try (KafkaProducer<byte[], byte[]> producer = new KafkaProducer<>(props, new ByteArraySerializer(), new ByteArraySerializer())) {
            producer.send(new ProducerRecord<>(topic, key.getBytes(StandardCharsets.UTF_8), value)).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <V> Deserializer<V> avro() {
        KafkaAvroDeserializer avro = new KafkaAvroDeserializer();
        avro.configure(Map.of("schema.registry.url", registryUrl(), "specific.avro.reader", true), false);
        return (Deserializer<V>) avro;
    }

    /** Reads until {@code expected} matching records arrive, then polls once more to catch extras. */
    private static <V> List<ConsumerRecord<String, V>> readCommitted(String topic, Deserializer<V> values, int expected,
                                                                    Predicate<ConsumerRecord<String, V>> filter) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ISOLATION_LEVEL_CONFIG, "read_committed");
        List<ConsumerRecord<String, V>> records = new ArrayList<>();
        try (KafkaConsumer<String, V> consumer = new KafkaConsumer<>(props, new StringDeserializer(), values)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 60_000;
            while (records.size() < expected && System.currentTimeMillis() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (filter.test(r)) {
                        records.add(r);
                    }
                });
            }
            consumer.poll(Duration.ofSeconds(3)).forEach(r -> {
                if (filter.test(r)) {
                    records.add(r);
                }
            });
        }
        return records;
    }

    private static String header(ConsumerRecord<?, ?> r, String name) {
        var h = r.headers().lastHeader(name);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }
}
