package com.trippulse.dashboard;

import com.sun.net.httpserver.HttpServer;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.contracts.SampleEvents;
import com.trippulse.contracts.Topics;
import com.trippulse.security.JwtSettings;
import com.trippulse.security.TripPulseJwtDecoders;
import com.trippulse.security.test.TestJwts;
import io.confluent.kafka.serializers.KafkaAvroSerializer;
import org.apache.avro.specific.SpecificRecord;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.lang.reflect.Type;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * The dashboard against real Kafka and Schema Registry (same images as docker-compose.yml): sign in,
 * open the live feed with a real STOMP client, publish the five event types, and watch them arrive
 * as deltas and in the snapshot. A stub orchestrator records what an override sends it.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OpsDashboardIT {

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

    static final String AGENT_PASSWORD = "agent-it-password";
    static final String ADMIN_PASSWORD = "admin-it-password";
    static final List<String[]> ORCHESTRATOR_CALLS = new CopyOnWriteArrayList<>();
    static HttpServer orchestrator;

    @BeforeAll
    static void topicsAndStubOrchestrator() throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic(Topics.DISRUPTIONS_RAW, 3, (short) 1),
                    new NewTopic(Topics.BOOKINGS_IMPACTED, 3, (short) 1),
                    new NewTopic(Topics.SAGA_PROGRESS, 3, (short) 1),
                    new NewTopic(Topics.REBOOKING_OUTCOMES, 3, (short) 1),
                    new NewTopic(Topics.COMMS_GENERATED, 3, (short) 1))).all().get();
        }
    }

    @AfterAll
    static void stopStub() {
        if (orchestrator != null) {
            orchestrator.stop(0);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) throws Exception {
        orchestrator = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        orchestrator.createContext("/api/v1/sagas/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            ORCHESTRATOR_CALLS.add(new String[]{exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Authorization"), body});
            byte[] answer = "{\"status\":\"RUNNING\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        orchestrator.start();
        r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        r.add("spring.kafka.consumer.properties.schema.registry.url", OpsDashboardIT::registryUrl);
        r.add("trippulse.dashboard.orchestrator-url", () -> "http://127.0.0.1:" + orchestrator.getAddress().getPort());
        // An indexed list comes from one property source as a whole: give every field of each user.
        r.add("trippulse.dashboard.users[0].username", () -> "agent");
        r.add("trippulse.dashboard.users[0].password", () -> AGENT_PASSWORD);
        r.add("trippulse.dashboard.users[0].roles[0]", () -> "AGENT");
        r.add("trippulse.dashboard.users[1].username", () -> "admin");
        r.add("trippulse.dashboard.users[1].password", () -> ADMIN_PASSWORD);
        r.add("trippulse.dashboard.users[1].roles[0]", () -> "ADMIN");
    }

    static String registryUrl() {
        return "http://" + SCHEMA_REGISTRY.getHost() + ":" + SCHEMA_REGISTRY.getMappedPort(8081);
    }

    @LocalServerPort
    int port;

    @Autowired
    TestRestTemplate http;

    @Test
    @SuppressWarnings("unchecked")
    void eventsFromKafkaReachTheLiveFeedAndTheSnapshot() throws Exception {
        String token = login("agent", AGENT_PASSWORD);
        List<Map<String, Object>> deltas = new CopyOnWriteArrayList<>();
        StompSession session = connect(token).get(15, TimeUnit.SECONDS);
        session.subscribe("/topic/ops", new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return Map.class;
            }

            @Override
            @SuppressWarnings("unchecked")
            public void handleFrame(StompHeaders headers, Object payload) {
                deltas.add((Map<String, Object>) payload);
            }
        });
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        String bookingId = "BK-IT-" + UUID.randomUUID().toString().substring(0, 8);

        // Arrives out of order on purpose: the outcome and message before the impact.
        publish(Topics.REBOOKING_OUTCOMES, bookingId, com.trippulse.avro.saga.RebookingOutcome
                .newBuilder(SampleEvents.rebooked()).setBookingId(bookingId).setSagaId("saga-" + bookingId)
                .setDecidedAt(now).build());
        publish(Topics.COMMS_GENERATED, bookingId, com.trippulse.avro.comms.CommunicationGenerated
                .newBuilder(SampleEvents.message()).setBookingId(bookingId).setSagaId("saga-" + bookingId)
                .setMessageId("msg-" + bookingId).setGeneratedAt(now).build());
        publish(Topics.DISRUPTIONS_RAW, "FLT:BA0117:2026-12-07", DisruptionEvent.newBuilder(SampleEvents.flightDelay())
                .setWindow(SampleEvents.window(now, Duration.ofHours(3))).setOccurredAt(now).build());
        publish(Topics.BOOKINGS_IMPACTED, bookingId, ImpactedBooking.newBuilder(SampleEvents.impactedRomeTrip())
                .setBookingId(bookingId).setAssessedAt(now).build());

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> assertThat(deltas.stream()
                .flatMap(d -> ((List<Map<String, Object>>) d.get("bookings")).stream())
                .anyMatch(b -> bookingId.equals(b.get("bookingId")) && "CRITICAL".equals(b.get("severityBand"))))
                .isTrue());

        Map<String, Object> snapshot = getJson("/api/v1/ops/snapshot", token);
        assertThat(((Number) snapshot.get("version")).longValue()).isPositive();
        Map<String, Object> booking = ((List<Map<String, Object>>) snapshot.get("bookings")).stream()
                .filter(b -> bookingId.equals(b.get("bookingId"))).findFirst().orElseThrow();
        assertThat(booking).containsEntry("severityBand", "CRITICAL").containsEntry("outcome", "REBOOKED")
                .containsEntry("sagaStatus", "COMPLETED").containsEntry("customer", "Ada Lovelace");
        assertThat((Map<String, Object>) booking.get("latestMessage")).containsEntry("mode", "LLM");
        Map<String, Object> disruption = ((List<Map<String, Object>>) snapshot.get("disruptions")).stream()
                .filter(d -> "FLT:BA0117:2026-12-07".equals(d.get("key"))).findFirst().orElseThrow();
        assertThat((List<Map<String, Object>>) disruption.get("places")).extracting(p -> p.get("code"))
                .containsExactly("LHR", "FCO");
        assertThat(((Number) disruption.get("affectedBookings")).intValue()).isPositive();
        session.disconnect();
    }

    @Test
    void theLiveFeedRefusesAConnectionWithoutAValidToken() {
        assertThatThrownBy(() -> connect(null).get(15, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .as("the browser needs the reason to know it must sign in again")
                .hasMessageContaining("a bearer token is required");
        assertThatThrownBy(() -> connect(TestJwts.agent().substring(7)).get(15, TimeUnit.SECONDS))
                .as("a token signed by someone else").isInstanceOf(ExecutionException.class);
    }

    @Test
    void signInIsCheckedAndTokensVerifyAgainstThePublishedKeySet() {
        ResponseEntity<String> wrong = http.postForEntity("/api/v1/auth/login",
                json("{\"username\":\"agent\",\"password\":\"nope-nope\"}"), String.class);
        assertThat(wrong.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String token = login("admin", ADMIN_PASSWORD);
        NimbusJwtDecoder services = NimbusJwtDecoder.withJwkSetUri("http://localhost:" + port + "/.well-known/jwks.json").build();
        services.setJwtValidator(TripPulseJwtDecoders.validator(JwtSettings.defaults()));
        Jwt jwt = services.decode(token);

        assertThat(jwt.getSubject()).isEqualTo("admin");
        assertThat(jwt.getClaimAsStringList("roles")).containsExactlyInAnyOrder("ADMIN", "AGENT");
        assertThat(getJson("/api/v1/auth/me", token)).containsKey("user");
    }

    @Test
    void anOverrideIsRelayedWithTheCallersOwnToken() {
        String token = login("agent", AGENT_PASSWORD);
        String sagaId = UUID.randomUUID().toString();
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<String> answer = http.exchange("/api/v1/ops/sagas/" + sagaId + "/approve", HttpMethod.POST,
                new HttpEntity<>("{\"note\":\"checked with the customer\"}", headers), String.class);

        assertThat(answer.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ORCHESTRATOR_CALLS).anySatisfy(call -> {
            assertThat(call[0]).isEqualTo("POST");
            assertThat(call[1]).isEqualTo("/api/v1/sagas/" + sagaId + "/approve");
            assertThat(call[2]).isEqualTo("Bearer " + token);
            assertThat(call[3]).isEqualTo("{\"note\":\"checked with the customer\"}");
        });
        ResponseEntity<String> anonymous = http.postForEntity("/api/v1/ops/sagas/" + sagaId + "/approve", json("{}"), String.class);
        assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ---------------------------------------------------------------------------------------------

    String login(String username, String password) {
        ResponseEntity<Map> response = http.postForEntity("/api/v1/auth/login",
                json("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return (String) response.getBody().get("accessToken");
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> getJson(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        ResponseEntity<Map> response = http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    static HttpEntity<String> json(String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, headers);
    }

    CompletableFuture<StompSession> connect(String token) {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new MappingJackson2MessageConverter());
        StompHeaders connect = new StompHeaders();
        if (token != null) {
            connect.add("Authorization", "Bearer " + token);
        }
        CompletableFuture<StompSession> connected = new CompletableFuture<>();
        client.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), connect,
                new StompSessionHandlerAdapter() {
                    @Override
                    public void afterConnected(StompSession session, StompHeaders headers) {
                        connected.complete(session);
                    }

                    @Override
                    public void handleException(StompSession s, org.springframework.messaging.simp.stomp.StompCommand c,
                                                StompHeaders h, byte[] p, Throwable e) {
                        connected.completeExceptionally(e);
                    }

                    @Override
                    public void handleTransportError(StompSession session, Throwable e) {
                        connected.completeExceptionally(e);
                    }

                    @Override
                    public void handleFrame(StompHeaders headers, Object payload) {
                        connected.completeExceptionally(new IllegalStateException("ERROR " + headers.get("message")));
                    }
                }).whenComplete((s, e) -> {
                    if (e != null) {
                        connected.completeExceptionally(e);
                    }
                });
        return connected;
    }

    static void publish(String topic, String key, SpecificRecord value) throws Exception {
        Properties p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        p.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        p.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, KafkaAvroSerializer.class);
        p.put("schema.registry.url", registryUrl());
        try (KafkaProducer<String, Object> producer = new KafkaProducer<>(p)) {
            producer.send(new ProducerRecord<>(topic, key, value)).get(30, TimeUnit.SECONDS);
        }
    }
}
