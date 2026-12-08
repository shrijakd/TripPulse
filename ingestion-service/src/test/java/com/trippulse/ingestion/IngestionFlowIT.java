package com.trippulse.ingestion;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import io.confluent.kafka.serializers.KafkaAvroDeserializer;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End to end through real infrastructure: HTTP feed, Redis replay guard, Avro over Schema
 * Registry, Kafka. Same images as docker-compose.yml.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.context.annotation.Import(com.trippulse.security.test.TestJwts.Decoder.class)
class IngestionFlowIT {

    static final Network NETWORK = Network.newNetwork();

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.2")
            .withNetwork(NETWORK)
            .withListener("kafka:19092");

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

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.kafka.producer.properties.schema.registry.url", IngestionFlowIT::registryUrl);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    static String registryUrl() {
        return "http://" + SCHEMA_REGISTRY.getHost() + ":" + SCHEMA_REGISTRY.getMappedPort(8081);
    }

    @BeforeAll
    static void createTopics() throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(Topics.DISRUPTIONS_RAW, 3, (short) 1),
                    new NewTopic(Topics.BOOKINGS_ITINERARY, 3, (short) 1))).all().get();
        }
    }

    @Autowired
    TestRestTemplate http;

    /** The API needs a token: these tests call it as an admin. */
    @org.junit.jupiter.api.BeforeEach
    void authenticate() {
        com.trippulse.security.test.TestJwts.actAs(http, com.trippulse.security.test.TestJwts.admin());
    }

    private ResponseEntity<String> postFlight(String updateId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        String body = """
                {"updateId":"%s","flightNumber":"BA117","origin":"LHR","destination":"FCO",
                 "scheduledDeparture":"2026-12-07T10:00:00Z","estimatedDeparture":"2026-12-07T13:00:00Z",
                 "status":"DELAYED","reportedAt":"2026-12-07T06:00:00Z"}""".formatted(updateId);
        return http.postForEntity("/api/v1/feeds/flight-status", new HttpEntity<>(body, headers), String.class);
    }

    private static <V> List<ConsumerRecord<String, V>> drain(String topic, int expected) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        // Kafka does not call configure() on deserializer instances passed to the constructor.
        KafkaAvroDeserializer avro = new KafkaAvroDeserializer();
        avro.configure(Map.of("schema.registry.url", registryUrl(), "specific.avro.reader", true), false);
        List<ConsumerRecord<String, V>> records = new ArrayList<>();
        try (KafkaConsumer<String, Object> consumer = new KafkaConsumer<>(props, new StringDeserializer(), avro)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 30_000;
            while (records.size() < expected && System.currentTimeMillis() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(r -> records.add(cast(r)));
            }
            // One more poll to catch unexpected extras (a duplicate that slipped through).
            consumer.poll(Duration.ofSeconds(2)).forEach(r -> records.add(cast(r)));
        }
        return records;
    }

    @SuppressWarnings("unchecked")
    private static <V> ConsumerRecord<String, V> cast(ConsumerRecord<String, Object> record) {
        return (ConsumerRecord<String, V>) (ConsumerRecord<?, ?>) record;
    }

    @Test
    void feedMessageIsPublishedOnceKeyedByImpactKeyWithHeaders() {
        ResponseEntity<String> first = postFlight("it-flight-1");
        ResponseEntity<String> replay = postFlight("it-flight-1");

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replay.getBody()).contains("DUPLICATE");

        List<ConsumerRecord<String, DisruptionEvent>> records = drain(Topics.DISRUPTIONS_RAW, 1);
        assertThat(records).filteredOn(r -> r.value().getSourceEventId().equals("it-flight-1")).singleElement()
                .satisfies(r -> {
                    assertThat(r.key()).isEqualTo("FLT:BA0117:2026-12-07");
                    assertThat(r.value().getDelayMinutes()).isEqualTo(180);
                    assertThat(new String(r.headers().lastHeader(TripPulseHeaders.IDEMPOTENCY_KEY).value(),
                            StandardCharsets.UTF_8)).isEqualTo(r.value().getEventId());
                    assertThat(r.value().getIngestedAt()).isNotNull();
                });
    }

    @Test
    void seededBookingsLandOnTheCompactedTopicKeyedByBookingId() {
        ResponseEntity<String> seeded = http.postForEntity("/api/v1/simulator/bookings?count=25&seed=5", null, String.class);
        assertThat(seeded.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        List<ConsumerRecord<String, BookingItinerary>> records = drain(Topics.BOOKINGS_ITINERARY, 25);
        assertThat(records).hasSize(25)
                .allSatisfy(r -> assertThat(r.key()).isEqualTo(r.value().getBookingId()));
    }
}
