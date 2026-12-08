package com.trippulse.observability;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Carries trace context across the places Spring cannot instrument for us: a Kafka Streams processor
 * (which builds its output records itself) and the transactional outbox (written in one thread,
 * published later by another, possibly after a restart).
 *
 * <p>The context travels as W3C Trace Context headers ({@code traceparent}, {@code tracestate}), the
 * same headers Spring Kafka writes and reads, so a trace continues across every hop.
 *
 * <p>Without tracing (tests, or tracing switched off) {@link #noop()} does nothing and costs nothing.
 */
public final class TraceHeaders {

    private static final TraceHeaders NOOP = new TraceHeaders(Tracer.NOOP, Propagator.NOOP);

    private final Tracer tracer;
    private final Propagator propagator;

    public TraceHeaders(Tracer tracer, Propagator propagator) {
        this.tracer = Objects.requireNonNull(tracer, "tracer");
        this.propagator = Objects.requireNonNull(propagator, "propagator");
    }

    public static TraceHeaders noop() {
        return NOOP;
    }

    /** The header names this propagator reads and writes, e.g. {@code traceparent}, {@code tracestate}. */
    public List<String> fields() {
        return propagator.fields();
    }

    /** True for a header that carries trace context and must not be copied blindly from hop to hop. */
    public boolean isTraceField(String header) {
        return fields().contains(header);
    }

    /** The current span's context as headers; empty when no span is active or tracing is off. */
    public Map<String, String> current() {
        Span span = tracer.currentSpan();
        return span == null ? Map.of() : of(span);
    }

    /** The given span's context as headers. */
    public Map<String, String> of(Span span) {
        Map<String, String> headers = new LinkedHashMap<>();
        propagator.inject(span.context(), headers, Map::put);
        return headers;
    }

    /**
     * Starts a span that continues the trace found in the headers, or a new trace when they carry
     * none. The caller ends it.
     *
     * @param name    the span name, low cardinality (for example {@code "impact assess"})
     * @param headers looks a header up by name; returns {@code null} when it is absent
     */
    public Span continueTrace(String name, Function<String, String> headers) {
        Span.Builder builder = propagator.extract(headers, (carrier, key) -> carrier.apply(key));
        return builder.name(name).start();
    }

    /** Puts the span in scope on this thread, so spans started inside become its children. */
    public Tracer.SpanInScope inScope(Span span) {
        return tracer.withSpan(span);
    }
}
