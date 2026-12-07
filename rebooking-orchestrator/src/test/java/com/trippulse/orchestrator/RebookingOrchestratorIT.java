package com.trippulse.orchestrator;

import com.trippulse.avro.common.CustomerRef;
import com.trippulse.avro.common.ItemType;
import com.trippulse.avro.common.TimeWindow;
import com.trippulse.avro.impact.AffectedItem;
import com.trippulse.avro.impact.ImpactKind;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.avro.saga.RebookingOutcome;
import com.trippulse.avro.saga.SagaProgressEvent;
import com.trippulse.contracts.SampleEvents;
import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import com.trippulse.orchestrator.application.FakeSupplierGateway;
import com.trippulse.orchestrator.application.port.out.SupplierGateway;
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
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The whole orchestrator against real Postgres, Redis, Kafka and Schema Registry (same images as
 * docker-compose.yml). Suppliers are faked in process: their HTTP contract has its own tests.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RebookingOrchestratorIT {

    static final Network NETWORK = Network.newNetwork();

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.9.2").withNetwork(NETWORK).withListener("kafka:19092");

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
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("trippulse_orchestrator").withUsername("trippulse_orchestrator").withPassword("trippulse");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    static final FakeSupplierGateway SUPPLIERS = new FakeSupplierGateway();

    @TestConfiguration
    static class FakeSuppliers {
        @Bean
        @Primary
        SupplierGateway fakeSupplierGateway() {
            return SUPPLIERS;
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        r.add("spring.kafka.consumer.properties.schema.registry.url", RebookingOrchestratorIT::registryUrl);
        r.add("spring.kafka.producer.properties.schema.registry.url", RebookingOrchestratorIT::registryUrl);
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        r.add("spring.data.redis.host", REDIS::getHost);
        r.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    static String registryUrl() {
        return "http://" + SCHEMA_REGISTRY.getHost() + ":" + SCHEMA_REGISTRY.getMappedPort(8081);
    }

    @BeforeAll
    static void topics() throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic(Topics.BOOKINGS_IMPACTED, 12, (short) 1),
                    new NewTopic(Topics.BOOKINGS_IMPACTED_DLT, 3, (short) 1),
                    new NewTopic(Topics.SAGA_PROGRESS, 12, (short) 1),
                    new NewTopic(Topics.REBOOKING_OUTCOMES, 12, (short) 1))).all().get();
        }
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    JdbcClient jdbc;

    static ImpactedBooking impact(String impactId, String bookingId, ItemType type, String itemId, String supplier) {
        Instant t0 = SampleEvents.T0;
        AffectedItem flight = AffectedItem.newBuilder().setItemId("F1").setItemType(ItemType.FLIGHT)
                .setWindow(new TimeWindow(t0, t0.plus(Duration.ofMinutes(150)))).setImpactKind(ImpactKind.DIRECT)
                .setReason("FLIGHT_DELAY +300 min").setSupplierId("BA").setName("BA0548").setLocationCode("LHR")
                .setSupplierReference("BA-PNR").build();
        AffectedItem item = AffectedItem.newBuilder().setItemId(itemId).setItemType(type)
                .setWindow(new TimeWindow(t0.plus(Duration.ofHours(5)), t0.plus(Duration.ofHours(8))))
                .setImpactKind(ImpactKind.KNOCK_ON).setReason("starts before arrival").setSupplierId(supplier)
                .setName("Item " + itemId).setLocationCode("FCO").setSupplierReference("REF-" + bookingId + "-" + itemId)
                .setAvailableFrom(t0.plus(Duration.ofHours(7))).build();
        return ImpactedBooking.newBuilder(SampleEvents.impactedRomeTrip())
                .setImpactId(impactId).setBookingId(bookingId).setAffectedItems(List.of(flight, item))
                .setCustomer(new CustomerRef("C-" + bookingId, "Ada Lovelace", "en"))
                .setDisruptionIngestedAt(Instant.now()).build();
    }

    static void publish(ImpactedBooking impact) {
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, KafkaAvroSerializer.class);
        p.put("schema.registry.url", registryUrl());
        try (KafkaProducer<String, Object> producer = new KafkaProducer<>(p)) {
            ProducerRecord<String, Object> record = new ProducerRecord<>(Topics.BOOKINGS_IMPACTED, impact.getBookingId(), impact);
            record.headers().add(TripPulseHeaders.CORRELATION_ID, "episode-it".getBytes(StandardCharsets.UTF_8));
            producer.send(record);
        }
    }

    static List<ConsumerRecord<String, Object>> read(String topic, java.util.function.Predicate<ConsumerRecord<String, Object>> until) {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, KafkaAvroDeserializer.class);
        p.put("schema.registry.url", registryUrl());
        p.put("specific.avro.reader", true);
        List<ConsumerRecord<String, Object>> records = new ArrayList<>();
        try (KafkaConsumer<String, Object> consumer = new KafkaConsumer<>(p)) {
            consumer.subscribe(List.of(topic));
            await().atMost(Duration.ofSeconds(60)).until(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(records::add);
                return records.stream().anyMatch(until);
            });
        }
        return records;
    }

    @Test
    void anImpactIsRebookedAndAnnouncedThroughTheOutbox() {
        publish(impact("imp-it-1", "BK-IT-1", ItemType.TOUR, "T1", "TOUR-FCO-VATICAN"));

        List<ConsumerRecord<String, Object>> outcomes = read(Topics.REBOOKING_OUTCOMES, r -> "BK-IT-1".equals(r.key()));
        RebookingOutcome outcome = (RebookingOutcome) outcomes.stream().filter(r -> "BK-IT-1".equals(r.key())).findFirst().orElseThrow().value();
        assertThat(outcome.getStatus().name()).isEqualTo("REBOOKED");
        assertThat(outcome.getChanges()).anySatisfy(c -> {
            assertThat(c.getItemId()).isEqualTo("T1");
            assertThat(c.getAction().name()).isEqualTo("RESCHEDULED");
            assertThat(c.getNewSupplierReference()).startsWith("CNF-");
        });
        var outcomeRecord = outcomes.stream().filter(r -> "BK-IT-1".equals(r.key())).findFirst().orElseThrow();
        assertThat(new String(outcomeRecord.headers().lastHeader(TripPulseHeaders.CORRELATION_ID).value(), StandardCharsets.UTF_8))
                .isEqualTo("episode-it");

        List<SagaProgressEvent> progress = read(Topics.SAGA_PROGRESS, r -> "BK-IT-1".equals(r.key())
                && ((SagaProgressEvent) r.value()).getStep().name().equals("CONFIRM_ALL")
                && ((SagaProgressEvent) r.value()).getStepStatus().name().equals("SUCCEEDED"))
                .stream().filter(r -> "BK-IT-1".equals(r.key())).map(r -> (SagaProgressEvent) r.value()).toList();
        assertThat(progress).extracting(SagaProgressEvent::getSequence).isSorted().doesNotHaveDuplicates();
        assertThat(progress.getFirst().getStepStatus().name()).isEqualTo("STARTED");

        assertThat(SUPPLIERS.calls).contains("cancel TOUR REF-BK-IT-1-T1");
        assertThat(http.getForObject("/api/v1/bookings/BK-IT-1/items", List.class)).hasSize(1);
        await().atMost(Duration.ofSeconds(10)).until(() ->
                jdbc.sql("SELECT count(*) FROM outbox_event WHERE published_at IS NULL").query(Integer.class).single() == 0);
    }

    @Test
    void aRedeliveredImpactDoesNotStartASecondSaga() {
        ImpactedBooking impact = impact("imp-it-dup", "BK-IT-DUP", ItemType.COACH, "C1", "COACH-FCO");
        publish(impact);
        publish(impact);
        publish(impact);

        read(Topics.REBOOKING_OUTCOMES, r -> "BK-IT-DUP".equals(r.key()));

        await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(10)).until(() ->
                jdbc.sql("SELECT count(*) FROM saga WHERE booking_id = 'BK-IT-DUP'").query(Integer.class).single() == 1);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE booking_id = 'BK-IT-DUP' AND topic = :t")
                .param("t", Topics.REBOOKING_OUTCOMES).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void aPlanWithACancellationWaitsForAnAgent() {
        SUPPLIERS.noOffers.add(com.trippulse.domain.booking.ItemType.GUIDE);
        publish(impact("imp-it-guide", "BK-IT-GUIDE", ItemType.GUIDE, "G1", "GUIDE-FCO"));

        await().atMost(Duration.ofSeconds(30)).until(() -> {
            List<Map<String, Object>> waiting = http.getForObject("/api/v1/sagas?status=AWAITING_APPROVAL&bookingId=BK-IT-GUIDE", List.class);
            return waiting != null && waiting.size() == 1;
        });
        List<Map<String, Object>> waiting = http.getForObject("/api/v1/sagas?bookingId=BK-IT-GUIDE", List.class);
        String sagaId = (String) waiting.getFirst().get("sagaId");

        var approved = http.postForEntity("/api/v1/sagas/" + sagaId + "/approve", Map.of("decidedBy", "agent-7", "note", "drop the guide"), Map.class);
        assertThat(approved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(http.postForEntity("/api/v1/sagas/" + sagaId + "/approve", Map.of("decidedBy", "agent-8"), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        RebookingOutcome outcome = (RebookingOutcome) read(Topics.REBOOKING_OUTCOMES, r -> "BK-IT-GUIDE".equals(r.key()))
                .stream().filter(r -> "BK-IT-GUIDE".equals(r.key())).findFirst().orElseThrow().value();
        assertThat(outcome.getStatus().name()).isEqualTo("REBOOKED");
        assertThat(outcome.getChanges()).anySatisfy(c -> assertThat(c.getAction().name()).isEqualTo("CANCELLED"));
    }

    @Test
    void anUnreadableRecordIsDeadLetteredWithItsReason() {
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class);
        try (KafkaProducer<String, byte[]> producer = new KafkaProducer<>(p)) {
            producer.send(new ProducerRecord<>(Topics.BOOKINGS_IMPACTED, "BK-POISON", "not avro".getBytes(StandardCharsets.UTF_8)));
        }

        Properties c = new Properties();
        c.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        c.put(ConsumerConfig.GROUP_ID_CONFIG, "it-dlt");
        c.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (KafkaConsumer<String, byte[]> consumer = new KafkaConsumer<>(c, new StringDeserializer(),
                new org.apache.kafka.common.serialization.ByteArrayDeserializer())) {
            consumer.subscribe(List.of(Topics.BOOKINGS_IMPACTED_DLT));
            List<ConsumerRecord<String, byte[]>> dlt = new ArrayList<>();
            await().atMost(Duration.ofSeconds(60)).until(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(dlt::add);
                return dlt.stream().anyMatch(r -> "BK-POISON".equals(r.key()));
            });
            ConsumerRecord<String, byte[]> dead = dlt.stream().filter(r -> "BK-POISON".equals(r.key())).findFirst().orElseThrow();
            assertThat(new String(dead.value(), StandardCharsets.UTF_8)).isEqualTo("not avro");
            assertThat(dead.headers().lastHeader(TripPulseHeaders.DLT_REASON)).isNotNull();
        }
    }
}
