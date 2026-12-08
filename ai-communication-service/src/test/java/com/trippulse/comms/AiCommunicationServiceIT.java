package com.trippulse.comms;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trippulse.avro.comms.CommunicationGenerated;
import com.trippulse.avro.comms.GenerationMode;
import com.trippulse.avro.common.CustomerRef;
import com.trippulse.avro.common.DisruptionType;
import com.trippulse.avro.common.ItemType;
import com.trippulse.avro.common.RebookingOutcomeStatus;
import com.trippulse.avro.common.SagaStep;
import com.trippulse.avro.common.SeverityBand;
import com.trippulse.avro.common.TimeWindow;
import com.trippulse.avro.saga.ChangeAction;
import com.trippulse.avro.saga.ItemChange;
import com.trippulse.avro.saga.RebookingOutcome;
import com.trippulse.comms.domain.Draft;
import com.trippulse.comms.domain.OutcomeFacts;
import com.trippulse.comms.domain.OutcomeStatus;
import com.trippulse.comms.domain.Window;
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
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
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
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The whole service against real Kafka, Schema Registry and Postgres (same images as
 * docker-compose.yml). The LLM is a scripted Spring AI ChatModel: it answers English requests with
 * a faithful draft, and French requests with a draft that promises a voucher.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "spring.ai.model.chat=scripted")
@org.springframework.context.annotation.Import(com.trippulse.security.test.TestJwts.Decoder.class)
class AiCommunicationServiceIT {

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
            .withDatabaseName("trippulse_comms").withUsername("trippulse_comms").withPassword("trippulse");

    static final AtomicInteger LLM_CALLS = new AtomicInteger();
    static final List<CommunicationGenerated> RECEIVED = new CopyOnWriteArrayList<>();
    static final List<ConsumerRecord<String, byte[]>> DEAD_LETTERS = new CopyOnWriteArrayList<>();
    static volatile boolean consuming = true;
    static Thread consumer;

    @TestConfiguration
    static class ScriptedLlm {

        @Bean
        ChatModel scriptedChatModel() {
            ObjectMapper json = new ObjectMapper();
            return new ChatModel() {
                @Override
                public ChatResponse call(Prompt prompt) {
                    LLM_CALLS.incrementAndGet();
                    Draft d = TestFacts.goodRebookedDraft();
                    String body = prompt.getContents().contains("language tag \"fr\"")
                            ? d.customerBody() + "\nWe have added a €50 voucher to say sorry."
                            : d.customerBody();
                    try {
                        String answer = json.writeValueAsString(Map.of("customerSubject", d.customerSubject(),
                                "customerBody", body, "agentHeadline", d.agentHeadline(),
                                "agentSummary", d.agentSummary(), "recommendedActions", d.recommendedActions()));
                        return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))));
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }
            };
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        r.add("spring.kafka.consumer.properties.schema.registry.url", AiCommunicationServiceIT::registryUrl);
        r.add("spring.kafka.producer.properties.schema.registry.url", AiCommunicationServiceIT::registryUrl);
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    }

    static String registryUrl() {
        return "http://" + SCHEMA_REGISTRY.getHost() + ":" + SCHEMA_REGISTRY.getMappedPort(8081);
    }

    @BeforeAll
    static void topicsAndConsumer() throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic(Topics.REBOOKING_OUTCOMES, 12, (short) 1),
                    new NewTopic(Topics.REBOOKING_OUTCOMES_DLT, 3, (short) 1),
                    new NewTopic(Topics.COMMS_GENERATED, 6, (short) 1))).all().get();
        }
        consumer = Thread.ofVirtual().start(AiCommunicationServiceIT::consume);
    }

    @AfterAll
    static void stopConsumer() throws InterruptedException {
        consuming = false;
        consumer.join(Duration.ofSeconds(10));
    }

    /** Reads comms.generated (Avro) and the DLT (raw) for the whole run. */
    static void consume() {
        Properties p = new Properties();
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ConsumerConfig.GROUP_ID_CONFIG, "it-" + UUID.randomUUID());
        p.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, org.apache.kafka.common.serialization.ByteArrayDeserializer.class);
        KafkaAvroDeserializer avro = new KafkaAvroDeserializer();
        avro.configure(Map.of("schema.registry.url", registryUrl(), "specific.avro.reader", true), false);
        try (KafkaConsumer<String, byte[]> c = new KafkaConsumer<>(p)) {
            c.subscribe(List.of(Topics.COMMS_GENERATED, Topics.REBOOKING_OUTCOMES_DLT));
            while (consuming) {
                for (ConsumerRecord<String, byte[]> r : c.poll(Duration.ofMillis(200))) {
                    if (r.topic().equals(Topics.COMMS_GENERATED)) {
                        RECEIVED.add((CommunicationGenerated) avro.deserialize(r.topic(), r.value()));
                    } else {
                        DEAD_LETTERS.add(r);
                    }
                }
            }
        }
    }

    @Autowired
    TestRestTemplate http;

    /** The API needs a token: these tests call it as an agent. */
    @org.junit.jupiter.api.BeforeEach
    void authenticate() {
        com.trippulse.security.test.TestJwts.actAs(http, com.trippulse.security.test.TestJwts.agent());
    }

    @Autowired
    JdbcClient jdbc;

    static void send(OutcomeFacts facts) throws Exception {
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, KafkaAvroSerializer.class);
        p.put("schema.registry.url", registryUrl());
        try (KafkaProducer<String, RebookingOutcome> producer = new KafkaProducer<>(p)) {
            producer.send(new ProducerRecord<>(Topics.REBOOKING_OUTCOMES, facts.bookingId(), toAvro(facts))).get();
        }
    }

    static List<CommunicationGenerated> received(String outcomeId) {
        return RECEIVED.stream().filter(m -> m.getOutcomeId().equals(outcomeId)).toList();
    }

    @Test
    void anOutcomeBecomesAnLlmMessageOnCommsGeneratedAndInTheLog() throws Exception {
        send(TestFacts.outcome("it-llm", OutcomeStatus.REBOOKED, "en"));

        await().atMost(Duration.ofSeconds(60)).until(() -> !received("it-llm").isEmpty());
        CommunicationGenerated m = received("it-llm").getFirst();
        assertThat(m.getGenerationMode()).isEqualTo(GenerationMode.LLM);
        assertThat(m.getModel()).isEqualTo("scripted/default");
        assertThat(m.getFallbackReason()).isNull();
        assertThat(m.getCustomerMessage().getBody()).contains("Dear Giulia", "Hotel Bellavista", TestFacts.HOTEL_REF);
        assertThat(m.getAgentSummary().getRiskFlags()).containsExactly("NEW_TIME_DIFFERS");
        assertThat(m.getBookingId()).isEqualTo(TestFacts.BOOKING);

        String list = http.getForObject("/api/v1/communications?bookingId=" + TestFacts.BOOKING, String.class);
        assertThat(list).contains(m.getMessageId(), "\"generationMode\":\"LLM\"");
    }

    @Test
    void aRedeliveredOutcomeIsRepublishedUnchangedWithoutASecondLlmCall() throws Exception {
        send(TestFacts.outcome("it-dup", OutcomeStatus.REBOOKED, "en"));
        await().atMost(Duration.ofSeconds(60)).until(() -> received("it-dup").size() == 1);
        int callsAfterFirst = LLM_CALLS.get();

        send(TestFacts.outcome("it-dup", OutcomeStatus.REBOOKED, "en"));
        await().atMost(Duration.ofSeconds(60)).until(() -> received("it-dup").size() == 2);

        assertThat(received("it-dup").get(1)).isEqualTo(received("it-dup").get(0));
        assertThat(LLM_CALLS.get()).isEqualTo(callsAfterFirst);
        assertThat(jdbc.sql("SELECT count(*) FROM communication WHERE outcome_id = 'it-dup'").query(Long.class).single())
                .isEqualTo(1);
    }

    @Test
    void anLlmDraftThatPromisesMoneyIsReplacedByTheTemplate() throws Exception {
        send(TestFacts.outcome("it-voucher", OutcomeStatus.REBOOKED, "fr"));

        await().atMost(Duration.ofSeconds(60)).until(() -> !received("it-voucher").isEmpty());
        CommunicationGenerated m = received("it-voucher").getFirst();
        assertThat(m.getGenerationMode()).isEqualTo(GenerationMode.FALLBACK_TEMPLATE);
        assertThat(m.getFallbackReason()).isEqualTo("GUARDRAIL_VIOLATION");
        assertThat(m.getGuardrailViolations()).anySatisfy(v -> assertThat(v).startsWith("MONEY_OR_COMPENSATION"));
        assertThat(m.getCustomerMessage().getLanguage()).isEqualTo("fr");
        assertThat(m.getCustomerMessage().getBody()).startsWith("Bonjour Giulia,").doesNotContain("voucher", "€");
    }

    @Test
    void anUnaffectedBookingGetsNoMessage() throws Exception {
        // Same key, so the same partition: once the REJECTED message is out, the earlier
        // NO_ACTION_NEEDED outcome has certainly been handled.
        send(TestFacts.outcome("it-noop", OutcomeStatus.NO_ACTION_NEEDED, "en"));
        send(TestFacts.outcome("it-after-noop", OutcomeStatus.REJECTED, "en"));

        await().atMost(Duration.ofSeconds(60)).until(() -> !received("it-after-noop").isEmpty());
        assertThat(received("it-noop")).isEmpty();
    }

    @Test
    void aRecordThatIsNotAnOutcomeGoesToTheDeadLetterTopic() throws Exception {
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class);
        try (KafkaProducer<String, byte[]> producer = new KafkaProducer<>(p)) {
            producer.send(new ProducerRecord<>(Topics.REBOOKING_OUTCOMES, "BK-poison",
                    "not avro".getBytes(StandardCharsets.UTF_8))).get();
        }

        await().atMost(Duration.ofSeconds(60)).until(() -> DEAD_LETTERS.stream().anyMatch(r -> "BK-poison".equals(r.key())));
        ConsumerRecord<String, byte[]> dead = DEAD_LETTERS.stream().filter(r -> "BK-poison".equals(r.key())).findFirst().orElseThrow();
        assertThat(new String(dead.value(), StandardCharsets.UTF_8)).isEqualTo("not avro");
        assertThat(dead.headers().lastHeader(TripPulseHeaders.DLT_REASON)).isNotNull();
    }

    static RebookingOutcome toAvro(OutcomeFacts f) {
        return RebookingOutcome.newBuilder()
                .setOutcomeId(f.outcomeId())
                .setSagaId(f.sagaId())
                .setBookingId(f.bookingId())
                .setImpactId(f.impactId())
                .setDisruptionId(f.disruptionId())
                .setDisruptionType(DisruptionType.valueOf(f.disruptionType()))
                .setDisruptionScopeKey(f.disruptionScopeKey())
                .setDisruptionWindow(window(f.disruptionWindow()))
                .setSeverityBand(SeverityBand.valueOf(f.severityBand()))
                .setStatus(RebookingOutcomeStatus.valueOf(f.status().name()))
                .setCustomer(new CustomerRef(f.customer().customerId(), f.customer().displayName(), f.customer().language()))
                .setChanges(f.changes().stream().map(c -> ItemChange.newBuilder()
                        .setItemId(c.itemId())
                        .setItemType(ItemType.valueOf(c.itemType()))
                        .setAction(ChangeAction.valueOf(c.action().name()))
                        .setOriginalSupplierId(c.originalSupplierId())
                        .setOriginalName(c.originalName())
                        .setOriginalWindow(window(c.originalWindow()))
                        .setNewSupplierId(c.newSupplierId())
                        .setNewName(c.newName())
                        .setNewWindow(c.newWindow() == null ? null : window(c.newWindow()))
                        .setNewSupplierReference(c.newReference())
                        .build()).toList())
                .setFailedStep(f.failedStep() == null ? null : SagaStep.valueOf(f.failedStep()))
                .setFailureReason(f.failureReason())
                .setDisruptionIngestedAt(f.disruptionIngestedAt())
                .setDecidedAt(f.decidedAt())
                .build();
    }

    static TimeWindow window(Window w) {
        return new TimeWindow(w.start(), w.end());
    }
}
