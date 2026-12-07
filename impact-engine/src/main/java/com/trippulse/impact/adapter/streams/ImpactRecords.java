package com.trippulse.impact.adapter.streams;

import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.contracts.TripPulseHeaders;
import com.trippulse.impact.adapter.avro.AvroMapping;
import com.trippulse.impact.application.BookingImpact;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.streams.processor.api.Record;

import java.nio.charset.StandardCharsets;

/** Builds the outgoing {@code bookings.impacted} record: key bookingId, standard headers. */
final class ImpactRecords {

    static final String SOURCE_SERVICE = "impact-engine";

    private ImpactRecords() {
    }

    /**
     * Fresh headers on purpose: the triggering record's headers (the alert's idempotency key, or
     * nothing for a booking update) must not leak onto the impact.
     */
    static Record<String, ImpactedBooking> of(BookingImpact impact, long timestamp) {
        RecordHeaders headers = new RecordHeaders();
        headers.add(TripPulseHeaders.IDEMPOTENCY_KEY, bytes(impact.impactId()));
        headers.add(TripPulseHeaders.CORRELATION_ID, bytes(impact.episode().episodeId()));
        headers.add(TripPulseHeaders.SOURCE_SERVICE, bytes(SOURCE_SERVICE));
        ImpactedBooking value = AvroMapping.toAvro(impact);
        return new Record<>(value.getBookingId(), value, timestamp, headers);
    }

    private static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
