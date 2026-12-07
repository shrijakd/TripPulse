package com.trippulse.ingestion.adapter.out.kafka;

import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import com.trippulse.domain.booking.Booking;
import com.trippulse.ingestion.application.PublishFailedException;
import com.trippulse.ingestion.application.port.out.BookingPublisher;
import org.apache.avro.specific.SpecificRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Writes booking state to the compacted bookings.itinerary topic, keyed by bookingId.
 * Sends are pipelined (fire all, then wait for all), so seeding thousands of bookings takes seconds.
 */
public class KafkaBookingPublisher implements BookingPublisher {

    private final KafkaTemplate<String, SpecificRecord> kafka;
    private final Duration timeout;
    private final Clock clock;

    public KafkaBookingPublisher(KafkaTemplate<String, SpecificRecord> kafka, Duration timeout, Clock clock) {
        this.kafka = kafka;
        this.timeout = timeout;
        this.clock = clock;
    }

    @Override
    public void publishAll(List<Booking> bookings) {
        var now = clock.instant();
        @SuppressWarnings("unchecked")
        CompletableFuture<SendResult<String, SpecificRecord>>[] sends = bookings.stream()
                .map(b -> {
                    ProducerRecord<String, SpecificRecord> record = new ProducerRecord<>(
                            Topics.BOOKINGS_ITINERARY, b.id().value(), BookingAvroMapper.toAvro(b, now));
                    record.headers().add(TripPulseHeaders.SOURCE_SERVICE,
                            KafkaDisruptionPublisher.SERVICE_NAME.getBytes(StandardCharsets.UTF_8));
                    return kafka.send(record);
                })
                .toArray(CompletableFuture[]::new);
        try {
            CompletableFuture.allOf(sends).get(timeout.toMillis() + bookings.size(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PublishFailedException("interrupted while publishing bookings", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new PublishFailedException("broker did not acknowledge all bookings", e);
        }
    }
}
