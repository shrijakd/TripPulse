package com.trippulse.contracts;

/**
 * Kafka record header names shared by every service.
 *
 * <p>Cross-cutting metadata goes in headers, not in Avro payloads. Tracing, idempotency and
 * dead-letter diagnostics then work the same way for every topic and never force a schema change.
 */
public final class TripPulseHeaders {

    /** Key a consumer stores in Redis to skip a record it has already processed. */
    public static final String IDEMPOTENCY_KEY = "tp-idempotency-key";

    /** Business correlation id (usually the disruption eventId) that ties a whole cascade together. */
    public static final String CORRELATION_ID = "tp-correlation-id";

    /** Name of the service that produced the record. */
    public static final String SOURCE_SERVICE = "tp-source-service";

    /** W3C trace context. Written and read by OpenTelemetry instrumentation, never by hand. */
    public static final String TRACEPARENT = "traceparent";

    /** Why a record was sent to a dead-letter topic. Alongside Spring Kafka's own kafka_dlt-* headers. */
    public static final String DLT_REASON = "tp-dlt-reason";

    private TripPulseHeaders() {
    }
}
