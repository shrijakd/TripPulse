package com.trippulse.observability.test;

import com.trippulse.observability.TraceHeaders;
import io.micrometer.tracing.otel.bridge.OtelBaggageManager;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelPropagator;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.samplers.Sampler;

import java.util.List;

/**
 * A real OpenTelemetry tracer that keeps finished spans in memory, wired the way Spring Boot wires
 * it (Micrometer Tracing bridge, W3C propagation). Tests assert on actual parent/child links and
 * {@code traceparent} headers instead of mocks.
 *
 * <p>Published in this module's test-jar. Consumers also need
 * {@code io.opentelemetry:opentelemetry-sdk-testing} in test scope.
 */
public final class TestTracing implements AutoCloseable {

    private final InMemorySpanExporter exporter = InMemorySpanExporter.create();
    private final SdkTracerProvider provider = SdkTracerProvider.builder()
            .setSampler(Sampler.alwaysOn())
            .addSpanProcessor(SimpleSpanProcessor.create(exporter))
            .build();
    private final OpenTelemetrySdk sdk = OpenTelemetrySdk.builder()
            .setTracerProvider(provider)
            .setPropagators(ContextPropagators.create(W3CTraceContextPropagator.getInstance()))
            .build();
    private final OtelTracer tracer;
    private final OtelPropagator propagator;

    public TestTracing() {
        io.opentelemetry.api.trace.Tracer otel = sdk.getTracer("trippulse-test");
        OtelCurrentTraceContext current = new OtelCurrentTraceContext();
        this.tracer = new OtelTracer(otel, current, event -> {
        }, new OtelBaggageManager(current, List.of(), List.of()));
        this.propagator = new OtelPropagator(sdk.getPropagators(), otel);
    }

    public OtelTracer tracer() {
        return tracer;
    }

    public OtelPropagator propagator() {
        return propagator;
    }

    public TraceHeaders traceHeaders() {
        return new TraceHeaders(tracer, propagator);
    }

    /** Spans ended so far, in the order they ended. */
    public List<SpanData> finishedSpans() {
        return exporter.getFinishedSpanItems();
    }

    /** A {@code traceparent} value for a new, sampled trace with the given ids (hex). */
    public static String traceparent(String traceId, String spanId) {
        return "00-" + traceId + "-" + spanId + "-01";
    }

    @Override
    public void close() {
        sdk.close();
    }
}
