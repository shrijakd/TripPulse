package com.trippulse.impact.adapter.streams;

import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.contracts.TripPulseHeaders;
import com.trippulse.impact.adapter.avro.AvroMapping;
import com.trippulse.impact.application.BookingImpact;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.streams.processor.api.Record;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Builds the outgoing {@code bookings.impacted} record: key bookingId, standard headers. */
final class ImpactRecords {

    static final String SOURCE_SERVICE = "impact-engine";

    private ImpactRecords() {
    }

    /**
     * Fresh headers on purpose: the triggering record's headers (the alert's idempotency key, or
     * nothing for a booking update) must not leak onto the impact. Trace context is the exception,
     * and it is not copied either: {@code trace} names the impact engine's own span as the parent,
     * so the trace shows this hop.
     */
    static Record<String, ImpactedBooking> of(BookingImpact impact, long timestamp, Map<String, String> trace) {
        RecordHeaders headers = new RecordHeaders();
        trace.forEach((name, value) -> headers.add(name, bytes(value)));
        headers.add(TripPulseHeaders.IDEMPOTENCY_KEY, bytes(impact.impactId()));
        headers.add(TripPulseHeaders.CORRELATION_ID, bytes(impact.episode().episodeId()));
        headers.add(TripPulseHeaders.SOURCE_SERVICE, bytes(SOURCE_SERVICE));
        ImpactedBooking value = AvroMapping.toAvro(impact);
        return new Record<>(value.getBookingId(), value, timestamp, headers);
    }

    /** The last value of a header as text, or {@code null}: the shape a trace propagator reads. */
    static String header(Headers headers, String name) {
        Header last = headers.lastHeader(name);
        return last == null ? null : new String(last.value(), StandardCharsets.UTF_8);
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
