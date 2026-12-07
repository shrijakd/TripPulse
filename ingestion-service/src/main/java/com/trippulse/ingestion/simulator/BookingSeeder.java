package com.trippulse.ingestion.simulator;

import com.trippulse.domain.booking.Booking;
import com.trippulse.ingestion.application.port.out.BookingPublisher;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;

/**
 * Seeds demo bookings into bookings.itinerary and re-anchors the demo world on the current hour,
 * so the next scenario run disrupts exactly these trips.
 *
 * <p>Booking ids are stable ("BK-00001" ...), so seeding again overwrites the previous set in the
 * compacted topic instead of piling up. The version is the seeding time, so a re-seed always wins.
 */
public final class BookingSeeder {

    public record SeedResult(int published, long seed, Instant anchor) {
    }

    private final BookingGenerator generator;
    private final BookingPublisher publisher;
    private final DemoWorld world;
    private final Clock clock;

    public BookingSeeder(BookingGenerator generator, BookingPublisher publisher, DemoWorld world, Clock clock) {
        this.generator = Objects.requireNonNull(generator);
        this.publisher = Objects.requireNonNull(publisher);
        this.world = Objects.requireNonNull(world);
        this.clock = Objects.requireNonNull(clock);
    }

    public SeedResult seed(int count, long seed) {
        Instant now = clock.instant();
        Instant anchor = now.truncatedTo(ChronoUnit.HOURS);
        List<Booking> bookings = generator.generate(count, seed, anchor, now.toEpochMilli());
        publisher.publishAll(bookings);
        world.reanchor(anchor);
        return new SeedResult(bookings.size(), seed, anchor);
    }
}
