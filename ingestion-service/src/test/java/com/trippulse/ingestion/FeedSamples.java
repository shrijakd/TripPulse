package com.trippulse.ingestion;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.ingestion.domain.feed.FlightStatusUpdate;
import com.trippulse.ingestion.domain.feed.SupplierStatusUpdate;
import com.trippulse.ingestion.domain.feed.WeatherAlert;

import java.time.Duration;
import java.time.Instant;

/** Feed messages used across ingestion tests. "Now" is 7 Dec 2026 06:00 UTC. */
public final class FeedSamples {

    public static final Instant NOW = Instant.parse("2026-12-07T06:00:00Z");
    public static final Instant DEPARTURE = Instant.parse("2026-12-07T10:00:00Z");

    private FeedSamples() {
    }

    public static FlightStatusUpdate delayed(String id, Duration delay) {
        return new FlightStatusUpdate(id, "ba 117", "lhr", "fco", DEPARTURE, DEPARTURE.plus(delay),
                FlightStatusUpdate.Status.DELAYED, NOW);
    }

    public static FlightStatusUpdate onTime(String id) {
        return new FlightStatusUpdate(id, "BA117", "LHR", "FCO", DEPARTURE, null, FlightStatusUpdate.Status.ON_TIME, NOW);
    }

    public static FlightStatusUpdate cancelled(String id) {
        return new FlightStatusUpdate(id, "BA117", "LHR", "FCO", DEPARTURE, null, FlightStatusUpdate.Status.CANCELLED, NOW);
    }

    public static WeatherAlert storm(String id, WeatherAlert.CapSeverity severity, boolean closesAirport) {
        return new WeatherAlert(id, "FCO", WeatherAlert.Phenomenon.STORM, severity,
                NOW.plus(Duration.ofHours(1)), NOW.plus(Duration.ofHours(7)), "Severe thunderstorm warning for Rome",
                95, closesAirport, NOW);
    }

    public static SupplierStatusUpdate closed(String id, Duration lasts) {
        Instant from = NOW.plus(Duration.ofHours(2));
        return new SupplierStatusUpdate(id, "TOUR-FCO-COLOSSEUM", ItemType.TOUR, SupplierStatusUpdate.Status.CLOSED,
                from, lasts == null ? null : from.plus(lasts), "Staff strike", NOW);
    }
}
