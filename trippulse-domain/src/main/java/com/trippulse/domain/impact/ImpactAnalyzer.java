package com.trippulse.domain.impact;

import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.booking.FlightSegment;
import com.trippulse.domain.booking.ItineraryItem;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.domain.shared.ItemId;
import com.trippulse.domain.shared.Preconditions;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Decides which items of a booking a disruption affects. Pure function: no I/O, no clock.
 *
 * <p>Two passes:
 * <ol>
 *   <li><b>Direct</b>: the item exposes the disruption's impact key, the disruption type can hit
 *       that item type, and the timing lines up.</li>
 *   <li><b>Knock-on</b>: when a flight is hit, estimate how far it slips. Later items that start
 *       before the slipped arrival plus a connection buffer cannot be reached in time.</li>
 * </ol>
 *
 * <p>The knock-on pass is what turns a "flight delayed 3h" signal into "the coach, the hotel
 * check-in and the 16:00 tour are all at risk". That is the value TripPulse adds over a raw feed.
 */
public final class ImpactAnalyzer {

    /** Time a traveller needs after landing (bags, immigration, transfer). */
    public static final Duration DEFAULT_CONNECTION_BUFFER = Duration.ofMinutes(90);

    /** Assumed slip when a flight is cancelled or its airline closes: next-day re-accommodation. */
    public static final Duration DEFAULT_CANCELLATION_SLIP = Duration.ofHours(24);

    private final Duration connectionBuffer;
    private final Duration cancellationSlip;
    private final SeverityScorer scorer;

    public ImpactAnalyzer() {
        this(DEFAULT_CONNECTION_BUFFER, DEFAULT_CANCELLATION_SLIP, new SeverityScorer());
    }

    public ImpactAnalyzer(Duration connectionBuffer, Duration cancellationSlip, SeverityScorer scorer) {
        this.connectionBuffer = Preconditions.requireNonNull(connectionBuffer, "connectionBuffer");
        this.cancellationSlip = Preconditions.requireNonNull(cancellationSlip, "cancellationSlip");
        this.scorer = Preconditions.requireNonNull(scorer, "scorer");
    }

    public Optional<ImpactAssessment> assess(Disruption disruption, Booking booking, Instant now) {
        Preconditions.requireNonNull(disruption, "disruption");
        Preconditions.requireNonNull(booking, "booking");
        Preconditions.requireNonNull(now, "now");

        if (!booking.isActive()) {
            return Optional.empty();
        }

        Map<ItemId, AffectedItem> affected = new LinkedHashMap<>();
        List<FlightSegment> hitFlights = new ArrayList<>();
        for (ItineraryItem item : booking.items()) {
            if (isDirectlyHit(disruption, item)) {
                Instant resume = item instanceof FlightSegment ? null : disruption.window().end();
                affected.put(item.id(), AffectedItem.direct(item, directReason(disruption), resume));
                if (item instanceof FlightSegment flight) {
                    hitFlights.add(flight);
                }
            }
        }
        if (affected.isEmpty()) {
            return Optional.empty();
        }

        for (FlightSegment flight : hitFlights) {
            Duration slip = flightSlip(disruption, flight);
            Instant reachableFrom = flight.window().end().plus(slip).plus(connectionBuffer);
            for (ItineraryItem later : booking.items()) {
                boolean after = !later.window().start().isBefore(flight.window().start());
                if (after && !affected.containsKey(later.id()) && later.window().start().isBefore(reachableFrom)) {
                    affected.put(later.id(), AffectedItem.knockOn(later,
                            "starts %s, before %s arrival + %d min connection (%s)".formatted(
                                    later.window().start(), flight.flightNumber(),
                                    connectionBuffer.toMinutes(), reachableFrom), reachableFrom));
                }
            }
        }

        List<AffectedItem> items = List.copyOf(affected.values());
        return Optional.of(new ImpactAssessment(
                disruption.id(), booking.id(), items, scorer.score(disruption, items, now), now));
    }

    private static boolean isDirectlyHit(Disruption d, ItineraryItem item) {
        if (!d.type().canDirectlyAffect(item.type()) || !item.impactKeys().contains(d.scope())) {
            return false;
        }
        return switch (d.scope()) {
            // Same flight on the same date: always hit, whatever the reported window.
            case ImpactKey.Flight ignored -> true;
            // A flight is hit by a location event only at the moment it uses that airport.
            case ImpactKey.Location loc when item instanceof FlightSegment f ->
                    (f.origin().equals(loc.code()) && d.window().contains(f.window().start()))
                            || (f.destination().equals(loc.code()) && d.window().contains(f.window().end()));
            case ImpactKey.Location ignored -> item.window().overlaps(d.window());
            case ImpactKey.Supplier ignored -> item.window().overlaps(d.window());
        };
    }

    /** How late the traveller will arrive at the end of this flight. */
    private Duration flightSlip(Disruption d, FlightSegment flight) {
        return switch (d.type()) {
            case FLIGHT_DELAY -> d.delay();
            case FLIGHT_CANCELLATION, SUPPLIER_CLOSURE -> cancellationSlip;
            case AIRPORT_CLOSURE, SEVERE_WEATHER -> {
                // Cannot depart (or land) until the location reopens.
                Instant blocked = flight.origin().equals(((ImpactKey.Location) d.scope()).code())
                        ? flight.window().start()
                        : flight.window().end();
                Duration wait = Duration.between(blocked, d.window().end());
                yield wait.isNegative() ? Duration.ZERO : wait;
            }
        };
    }

    private static String directReason(Disruption d) {
        String base = d.type() + " on " + d.scope().value();
        return d.type() == DisruptionType.FLIGHT_DELAY
                ? base + " (+" + d.delay().toMinutes() + " min)"
                : base + " during " + d.window().start() + " to " + d.window().end();
    }
}
