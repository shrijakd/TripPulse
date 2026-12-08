package com.trippulse.observability;

import com.trippulse.observability.test.TestTracing;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.opentelemetry.sdk.trace.data.SpanData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TraceHeadersTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String PARENT_SPAN = "00f067aa0ba902b7";

    private final TestTracing tracing = new TestTracing();
    private final TraceHeaders headers = tracing.traceHeaders();

    @AfterEach
    void close() {
        tracing.close();
    }

    @Test
    void aSpanContinuesTheTraceItsHeadersCarry() {
        Map<String, String> incoming = Map.of("traceparent", TestTracing.traceparent(TRACE_ID, PARENT_SPAN));

        Span span = headers.continueTrace("impact assess", incoming::get);
        span.end();

        SpanData data = tracing.finishedSpans().getFirst();
        assertThat(data.getName()).isEqualTo("impact assess");
        assertThat(data.getTraceId()).isEqualTo(TRACE_ID);
        assertThat(data.getParentSpanId()).isEqualTo(PARENT_SPAN);
    }

    @Test
    void withoutHeadersASpanStartsANewTrace() {
        Span span = headers.continueTrace("outbox publish", name -> null);
        span.end();

        SpanData data = tracing.finishedSpans().getFirst();
        assertThat(data.getParentSpanContext().isValid()).isFalse();
        assertThat(data.getTraceId()).isNotEqualTo(TRACE_ID).hasSize(32);
    }

    @Test
    void theHeadersOfASpanNameItAsTheParentOfTheNextHop() {
        Span span = headers.continueTrace("impact assess", Map.of("traceparent", TestTracing.traceparent(TRACE_ID, PARENT_SPAN))::get);

        Map<String, String> outgoing = headers.of(span);
        span.end();

        assertThat(outgoing.get("traceparent"))
                .isEqualTo(TestTracing.traceparent(TRACE_ID, span.context().spanId()));
    }

    @Test
    void currentIsTheSpanInScopeAndEmptyOutsideOne() {
        assertThat(headers.current()).isEmpty();

        Span span = headers.continueTrace("saga advance", name -> null);
        try (Tracer.SpanInScope ignored = headers.inScope(span)) {
            assertThat(headers.current().get("traceparent")).contains(span.context().spanId());
        } finally {
            span.end();
        }
        assertThat(headers.current()).isEmpty();
    }

    @Test
    void knowsWhichHeadersCarryTraceContext() {
        assertThat(headers.isTraceField("traceparent")).isTrue();
        assertThat(headers.isTraceField("tp-correlation-id")).isFalse();
    }

    @Test
    void theNoopCarrierWritesNothingAndStillReturnsASpan() {
        TraceHeaders noop = TraceHeaders.noop();

        Span span = noop.continueTrace("anything", Map.of("traceparent", TestTracing.traceparent(TRACE_ID, PARENT_SPAN))::get);

        assertThat(span).isNotNull();
        assertThat(noop.of(span)).isEmpty();
        assertThat(noop.current()).isEmpty();
        span.end();
    }
}
