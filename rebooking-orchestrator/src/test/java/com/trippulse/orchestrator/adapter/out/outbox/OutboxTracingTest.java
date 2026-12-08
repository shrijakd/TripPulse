package com.trippulse.orchestrator.adapter.out.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trippulse.contracts.TripPulseHeaders;
import com.trippulse.observability.test.TestTracing;
import com.trippulse.orchestrator.adapter.out.persistence.OutboxEncoder.OutboxRow;
import com.trippulse.orchestrator.domain.Saga;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.tracing.Span;
import io.opentelemetry.sdk.trace.data.SpanData;
import org.apache.avro.specific.SpecificRecordBase;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static com.trippulse.orchestrator.Fixtures.T0;
import static com.trippulse.orchestrator.Fixtures.TOUR;
import static com.trippulse.orchestrator.Fixtures.knockOn;
import static com.trippulse.orchestrator.Fixtures.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The outbox splits a trace in two: a saga step writes the event, the relay publishes it later on
 * another thread. The row carries the trace context across that gap.
 */
class OutboxTracingTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String SAGA_SPAN = "00f067aa0ba902b7";

    private final TestTracing tracing = new TestTracing();
    private final ObjectMapper json = new ObjectMapper();

    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, SpecificRecordBase> kafka = mock(KafkaTemplate.class);
    private final List<ProducerRecord<String, SpecificRecordBase>> sent = new ArrayList<>();
    private final List<Span> spanDuringSend = new ArrayList<>();
    private final OutboxRelay relay = new OutboxRelay(null, null, kafka, tracing.traceHeaders(), Clock.systemUTC(),
            100, Duration.ofSeconds(5), new SimpleMeterRegistry());

    OutboxTracingTest() {
        when(kafka.send(any(ProducerRecord.class))).thenAnswer(call -> {
            sent.add(call.getArgument(0));
            spanDuringSend.add(tracing.tracer().currentSpan());
            return CompletableFuture.completedFuture(mock(SendResult.class));
        });
    }

    @AfterEach
    void close() {
        tracing.close();
    }

    private OutboxRow encodedInsideTheSagaSpan() {
        Span saga = tracing.traceHeaders().continueTrace("saga step",
                Map.of("traceparent", TestTracing.traceparent(TRACE_ID, SAGA_SPAN))::get);
        try (var ignored = tracing.traceHeaders().inScope(saga)) {
            Saga started = Saga.start(request("imp-1", knockOn(TOUR)), T0);
            return new AvroOutboxEncoder(tracing.traceHeaders()::current).encode(started, started.pendingEvents().getFirst());
        } finally {
            saga.end();
        }
    }

    private OutboxRelay.Row stored(OutboxRow row) throws Exception {
        return new OutboxRelay.Row(1, row.topic(), row.key(), row.eventType(), row.payload(), json.writeValueAsString(row.headers()));
    }

    private static String header(ProducerRecord<?, ?> record, String name) {
        var h = record.headers().lastHeader(name);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }

    @Test
    void theRowRemembersTheTraceOfTheSagaStepThatWroteIt() {
        OutboxRow row = encodedInsideTheSagaSpan();

        SpanData step = tracing.finishedSpans().getFirst();
        assertThat(row.headers().get("traceparent")).isEqualTo(TestTracing.traceparent(TRACE_ID, step.getSpanId()));
        assertThat(row.headers()).containsKey(TripPulseHeaders.CORRELATION_ID);
    }

    @Test
    void theRelayPublishesInsideASpanThatContinuesThatTrace() throws Exception {
        OutboxRow row = encodedInsideTheSagaSpan();
        String stepSpan = tracing.finishedSpans().getFirst().getSpanId();

        relay.send(stored(row)).get();

        SpanData publish = tracing.finishedSpans().stream().filter(s -> s.getName().equals("outbox publish")).findFirst().orElseThrow();
        assertThat(publish.getTraceId()).isEqualTo(TRACE_ID);
        assertThat(publish.getParentSpanId()).isEqualTo(stepSpan);
        assertThat(publish.getAttributes().asMap().toString()).contains("messaging.destination.name=" + row.topic());
        assertThat(spanDuringSend.getFirst()).as("the observed send runs inside the publish span").isNotNull()
                .satisfies(s -> assertThat(s.context().spanId()).isEqualTo(publish.getSpanId()));
    }

    @Test
    void theStoredTraceHeadersAreNotCopiedOntoTheRecordButTheOthersAre() throws Exception {
        OutboxRow row = encodedInsideTheSagaSpan();

        relay.send(stored(row)).get();

        ProducerRecord<String, SpecificRecordBase> record = sent.getFirst();
        assertThat(header(record, "traceparent")).as("the observed send writes its own").isNull();
        assertThat(header(record, TripPulseHeaders.CORRELATION_ID)).isEqualTo("episode-1");
        assertThat(header(record, TripPulseHeaders.IDEMPOTENCY_KEY)).isEqualTo(row.eventId().toString());
    }

    @Test
    void aRowWrittenWithoutATraceIsSentWithoutStartingOne() throws Exception {
        Saga started = Saga.start(request("imp-1", knockOn(TOUR)), T0);
        OutboxRow row = new AvroOutboxEncoder().encode(started, started.pendingEvents().getFirst());

        relay.send(stored(row)).get();

        assertThat(sent).hasSize(1);
        assertThat(spanDuringSend.getFirst()).isNull();
        assertThat(tracing.finishedSpans()).isEmpty();
    }

    @Test
    void aFailedSendEndsTheSpanWithTheError() throws Exception {
        when(kafka.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));
        OutboxRow row = encodedInsideTheSagaSpan();

        CompletableFuture<?> result = relay.send(stored(row));

        assertThat(result).isCompletedExceptionally();
        SpanData publish = tracing.finishedSpans().stream().filter(s -> s.getName().equals("outbox publish")).findFirst().orElseThrow();
        assertThat(publish.getStatus().getStatusCode().name()).isEqualTo("ERROR");
    }
}
