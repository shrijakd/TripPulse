package com.trippulse.ingestion.simulator;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * The fictional-but-plausible world the simulator plays in: a flight schedule and the suppliers at
 * each destination.
 *
 * <p>Flight times are offsets from an <em>anchor</em> instant (set when bookings are seeded). The
 * booking generator and the scenario planner both read this one catalog, so when a scenario says
 * "AZ0203 is delayed", the seeded bookings really contain AZ0203 on that date.
 */
public final class DemoCatalog {

    public record ScheduledFlight(String flightNumber, String airline, String origin, String destination,
                                  Duration departsAfterAnchor, Duration blockTime) {

        public Instant departure(Instant anchor) {
            return anchor.plus(departsAfterAnchor);
        }

        public Instant arrival(Instant anchor) {
            return departure(anchor).plus(blockTime);
        }
    }

    public record Supplier(String id, String name) {
    }

    public record Destination(String code, List<Supplier> hotels, List<Supplier> tours, Supplier guide,
                              Supplier coach, ScheduledFlight returnFlight) {
    }

    /** Outbound flights. Five of eight go to Rome (FCO), where the storm scenario hits. */
    public static final List<ScheduledFlight> OUTBOUND = List.of(
            new ScheduledFlight("BA0548", "BA", "LHR", "FCO", Duration.ofHours(2), Duration.ofMinutes(150)),
            new ScheduledFlight("AZ0203", "AZ", "LHR", "FCO", Duration.ofHours(4), Duration.ofMinutes(155)),
            new ScheduledFlight("AF1404", "AF", "CDG", "FCO", Duration.ofHours(3), Duration.ofMinutes(125)),
            new ScheduledFlight("LH0232", "LH", "FRA", "FCO", Duration.ofHours(5), Duration.ofMinutes(110)),
            new ScheduledFlight("IB3230", "IB", "MAD", "FCO", Duration.ofHours(6), Duration.ofMinutes(145)),
            new ScheduledFlight("BA0478", "BA", "LHR", "BCN", Duration.ofMinutes(150), Duration.ofMinutes(135)),
            new ScheduledFlight("AF1148", "AF", "CDG", "BCN", Duration.ofHours(5), Duration.ofMinutes(115)),
            new ScheduledFlight("LH1754", "LH", "FRA", "ATH", Duration.ofHours(3), Duration.ofMinutes(170)));

    public static final Map<String, Destination> DESTINATIONS = Map.of(
            "FCO", new Destination("FCO",
                    List.of(new Supplier("HTL-FCO-COLOSSEO", "Hotel Colosseo"),
                            new Supplier("HTL-FCO-TREVI", "Trevi Palace"),
                            new Supplier("HTL-FCO-NAVONA", "Navona Suites")),
                    List.of(new Supplier("TOUR-FCO-COLOSSEUM", "Colosseum Underground"),
                            new Supplier("TOUR-FCO-VATICAN", "Vatican Museums Early Access")),
                    new Supplier("GUIDE-FCO", "Rome walking guide"),
                    new Supplier("COACH-FCO", "Fiumicino airport transfer"),
                    new ScheduledFlight("AZ0204", "AZ", "FCO", "LHR", Duration.ofHours(4 * 24 + 5), Duration.ofMinutes(160))),
            "BCN", new Destination("BCN",
                    List.of(new Supplier("HTL-BCN-RAMBLA", "Hotel Rambla"),
                            new Supplier("HTL-BCN-GOTIC", "Gothic Quarter Inn")),
                    List.of(new Supplier("TOUR-BCN-SAGRADA", "Sagrada Familia guided visit"),
                            new Supplier("TOUR-BCN-MONTJUIC", "Montjuic cable car and castle")),
                    new Supplier("GUIDE-BCN", "Barcelona old town guide"),
                    new Supplier("COACH-BCN", "El Prat airport transfer"),
                    new ScheduledFlight("BA0479", "BA", "BCN", "LHR", Duration.ofHours(4 * 24 + 3), Duration.ofMinutes(140))),
            "ATH", new Destination("ATH",
                    List.of(new Supplier("HTL-ATH-PLAKA", "Plaka View Hotel")),
                    List.of(new Supplier("TOUR-ATH-ACROPOLIS", "Acropolis at opening time")),
                    new Supplier("GUIDE-ATH", "Athens history guide"),
                    new Supplier("COACH-ATH", "Athens airport transfer"),
                    new ScheduledFlight("LH1755", "LH", "ATH", "FRA", Duration.ofHours(4 * 24 + 4), Duration.ofMinutes(175))));

    private DemoCatalog() {
    }

    public static Optional<ScheduledFlight> flight(String flightNumber) {
        return Stream.concat(OUTBOUND.stream(), DESTINATIONS.values().stream().map(Destination::returnFlight))
                .filter(f -> f.flightNumber().equals(flightNumber))
                .findFirst();
    }

    public static Destination destination(String code) {
        Destination d = DESTINATIONS.get(code);
        if (d == null) {
            throw new IllegalArgumentException("no demo destination " + code);
        }
        return d;
    }
}
