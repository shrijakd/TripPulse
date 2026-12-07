package com.trippulse.orchestrator.adapter.in.kafka;

import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import com.trippulse.orchestrator.application.port.in.AcceptImpactUseCase;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * Consumes bookings.impacted. The listener only records the saga (one short transaction) and hands
 * it to the dispatcher; supplier calls happen on other threads, so a slow supplier never stalls
 * the partition or triggers a consumer rebalance.
 *
 * <p>Errors: a malformed record is dead-lettered at once; a database or Redis hiccup is retried
 * with backoff by the container's error handler, then dead-lettered (see KafkaConfig).
 */
public class ImpactedBookingListener {

    private static final Logger log = LoggerFactory.getLogger(ImpactedBookingListener.class);

    private final AcceptImpactUseCase intake;

    public ImpactedBookingListener(AcceptImpactUseCase intake) {
        this.intake = intake;
    }

    @KafkaListener(id = "impacted-bookings", topics = Topics.BOOKINGS_IMPACTED,
            concurrency = "${trippulse.orchestrator.listener-concurrency:3}")
    public void onImpact(ConsumerRecord<String, ImpactedBooking> record) {
        ImpactedBooking impact = record.value();
        if (impact == null) {
            log.warn("Skipping tombstone at {}-{}@{}", record.topic(), record.partition(), record.offset());
            return;
        }
        Instant triggeredAt = record.timestamp() > 0 ? Instant.ofEpochMilli(record.timestamp()) : null;
        var acceptance = intake.accept(ImpactMapping.toRequest(impact, header(record, TripPulseHeaders.CORRELATION_ID),
                triggeredAt));
        log.debug("Impact {} for booking {}: {}", impact.getImpactId(), impact.getBookingId(), acceptance);
    }

    private static String header(ConsumerRecord<?, ?> record, String name) {
        Header h = record.headers().lastHeader(name);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }
}
