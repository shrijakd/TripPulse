package com.trippulse.ingestion.simulator;

import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.booking.BookingStatus;
import com.trippulse.domain.booking.CoachTransfer;
import com.trippulse.domain.booking.Customer;
import com.trippulse.domain.booking.FlightSegment;
import com.trippulse.domain.booking.GuideAssignment;
import com.trippulse.domain.booking.HotelStay;
import com.trippulse.domain.booking.ItineraryItem;
import com.trippulse.domain.booking.TourSlot;
import com.trippulse.domain.shared.BookingId;
import com.trippulse.domain.shared.CustomerId;
import com.trippulse.domain.shared.FlightNumber;
import com.trippulse.domain.shared.ItemId;
import com.trippulse.domain.shared.LocationCode;
import com.trippulse.domain.shared.Preconditions;
import com.trippulse.domain.shared.SupplierId;
import com.trippulse.domain.shared.TimeWindow;
import com.trippulse.ingestion.simulator.DemoCatalog.Destination;
import com.trippulse.ingestion.simulator.DemoCatalog.ScheduledFlight;
import com.trippulse.ingestion.simulator.DemoCatalog.Supplier;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

/**
 * Generates realistic package-holiday bookings around the demo catalog.
 *
 * <p>Deterministic for a given (seed, anchor), so a demo or a test can be replayed exactly. Each
 * trip is: outbound flight, airport coach, hotel, a same-evening tour (often), a next-day tour,
 * sometimes a guide, and the flight home. The same-evening tour is what makes knock-on impacts
 * visible when an inbound flight slips.
 */
public final class BookingGenerator {

    public static final int MAX_BOOKINGS = 20_000;

    private static final List<String> FIRST_NAMES = List.of(
            "Ada", "Grace", "Alan", "Katherine", "Linus", "Margaret", "Tim", "Barbara", "Dennis", "Radia",
            "Ken", "Frances", "Guido", "Hedy", "James", "Sophie", "Carlos", "Amara", "Hiro", "Priya");
    private static final List<String> LAST_NAMES = List.of(
            "Lovelace", "Hopper", "Turing", "Johnson", "Torvalds", "Hamilton", "Berners-Lee", "Liskov",
            "Ritchie", "Perlman", "Thompson", "Allen", "Rossi", "Lamarr", "Gosling", "Wilson", "Garcia",
            "Okafor", "Tanaka", "Sharma");
    private static final List<String> LANGUAGES = List.of("en", "en", "en", "es", "de", "fr", "it");

    public List<Booking> generate(int count, long seed, Instant anchor, long version) {
        Preconditions.require(count > 0 && count <= MAX_BOOKINGS, "count must be 1.." + MAX_BOOKINGS);
        Preconditions.requireNonNull(anchor, "anchor");
        Random random = new Random(seed);
        return IntStream.range(0, count)
                .mapToObj(i -> booking(i, random, anchor, version))
                .toList();
    }

    private Booking booking(int index, Random random, Instant anchor, long version) {
        ScheduledFlight outbound = pick(random, DemoCatalog.OUTBOUND);
        Destination destination = DemoCatalog.destination(outbound.destination());
        LocationCode dest = LocationCode.of(destination.code());
        Instant arrival = outbound.arrival(anchor);
        Instant arrivalDay = arrival.truncatedTo(ChronoUnit.DAYS);

        List<ItineraryItem> items = new ArrayList<>();
        items.add(flight("F1", outbound, anchor, random));

        items.add(new CoachTransfer(ItemId.of("C1"), SupplierId.of(destination.coach().id()), destination.coach().name(),
                dest, TimeWindow.of(arrival.plus(Duration.ofMinutes(45)), Duration.ofHours(1)), ref(random)));

        Supplier hotel = pick(random, destination.hotels());
        Instant checkOut = arrivalDay.plus(Duration.ofDays(3)).plus(Duration.ofHours(10));
        items.add(new HotelStay(ItemId.of("H1"), SupplierId.of(hotel.id()), hotel.name(), dest,
                TimeWindow.of(arrival.plus(Duration.ofHours(2)), checkOut), ref(random)));

        List<Supplier> tours = destination.tours();
        if (random.nextDouble() < 0.7) {
            Supplier tour = pick(random, tours);
            Instant start = arrival.plus(Duration.ofMinutes(180 + 30L * random.nextInt(7)));
            items.add(new TourSlot(ItemId.of("T1"), SupplierId.of(tour.id()), tour.name(), dest,
                    TimeWindow.of(start, Duration.ofHours(2)), ref(random)));
        }
        if (random.nextDouble() < 0.5) {
            Supplier tour = pick(random, tours);
            Instant start = arrivalDay.plus(Duration.ofDays(1)).plus(Duration.ofHours(10));
            items.add(new TourSlot(ItemId.of("T2"), SupplierId.of(tour.id()), tour.name(), dest,
                    TimeWindow.of(start, Duration.ofHours(3)), ref(random)));
        }
        if (random.nextDouble() < 0.4) {
            Instant start = arrivalDay.plus(Duration.ofDays(2)).plus(Duration.ofHours(9));
            items.add(new GuideAssignment(ItemId.of("G1"), SupplierId.of(destination.guide().id()),
                    destination.guide().name(), dest, TimeWindow.of(start, Duration.ofHours(8)), ref(random)));
        }
        items.add(flight("F2", destination.returnFlight(), anchor, random));

        String name = pick(random, FIRST_NAMES) + " " + pick(random, LAST_NAMES);
        Customer customer = new Customer(CustomerId.of("CU-%05d".formatted(index + 1)), name, pick(random, LANGUAGES));
        return new Booking(BookingId.of("BK-%05d".formatted(index + 1)), customer, BookingStatus.CONFIRMED, items, version);
    }

    private static FlightSegment flight(String itemId, ScheduledFlight f, Instant anchor, Random random) {
        return new FlightSegment(ItemId.of(itemId), SupplierId.of(f.airline()), FlightNumber.of(f.flightNumber()),
                LocationCode.of(f.origin()), LocationCode.of(f.destination()),
                TimeWindow.of(f.departure(anchor), f.arrival(anchor)), ref(random));
    }

    private static String ref(Random random) {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder sb = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    private static <T> T pick(Random random, List<T> options) {
        return options.get(random.nextInt(options.size()));
    }
}
