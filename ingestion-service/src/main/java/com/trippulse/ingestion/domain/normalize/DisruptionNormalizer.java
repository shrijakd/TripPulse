package com.trippulse.ingestion.domain.normalize;

import com.trippulse.domain.disruption.AlertLevel;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.shared.DisruptionId;
import com.trippulse.domain.shared.FlightNumber;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.domain.shared.LocationCode;
import com.trippulse.domain.shared.Preconditions;
import com.trippulse.domain.shared.SupplierId;
import com.trippulse.domain.shared.TimeWindow;
import com.trippulse.ingestion.domain.feed.FeedMessage;
import com.trippulse.ingestion.domain.feed.FlightStatusUpdate;
import com.trippulse.ingestion.domain.feed.SupplierStatusUpdate;
import com.trippulse.ingestion.domain.feed.WeatherAlert;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/**
 * Translates each feed's vocabulary into the shared {@link Disruption} model. Pure: no I/O, and
 * "now" is a parameter.
 *
 * <p>Every rule that drops or reshapes a signal lives here, in one place, where it is unit-tested.
 * Downstream services can then trust that every event on {@code disruptions.raw} is actionable
 * and well formed.
 */
public final class DisruptionNormalizer {

    private final FeedRules rules;

    public DisruptionNormalizer(FeedRules rules) {
        this.rules = Preconditions.requireNonNull(rules, "rules");
    }

    public NormalizationResult normalize(FeedMessage message, DisruptionSource source, Instant now) {
        Preconditions.requireNonNull(message, "message");
        Preconditions.requireNonNull(source, "source");
        Preconditions.requireNonNull(now, "now");
        DisruptionId id = EventIds.forSourceEvent(source, message.sourceEventId());
        return switch (message) {
            case FlightStatusUpdate f -> flight(f, id, source);
            case WeatherAlert w -> weather(w, id, source, now);
            case SupplierStatusUpdate s -> supplier(s, id, source);
        };
    }

    private NormalizationResult flight(FlightStatusUpdate f, DisruptionId id, DisruptionSource source) {
        FlightNumber flightNumber = FlightNumber.of(f.flightNumber());
        ImpactKey scope = ImpactKey.flight(flightNumber,
                f.scheduledDeparture().atZone(ZoneOffset.UTC).toLocalDate());

        if (f.status() == FlightStatusUpdate.Status.CANCELLED) {
            Disruption d = new Disruption(id, f.updateId(), DisruptionType.FLIGHT_CANCELLATION, source, scope,
                    AlertLevel.HIGH, TimeWindow.of(f.scheduledDeparture(), rules.cancellationWindow()), null,
                    "%s %s-%s cancelled".formatted(flightNumber, f.origin(), f.destination()), f.reportedAt());
            return new NormalizationResult.Accepted(new NormalizedDisruption(d, flightDetails(f, 0)));
        }

        Duration delay = f.estimatedDeparture() == null
                ? Duration.ZERO
                : Duration.between(f.scheduledDeparture(), f.estimatedDeparture()).truncatedTo(ChronoUnit.MINUTES);
        if (delay.compareTo(rules.minFlightDelay()) < 0) {
            String reason = delay.isPositive()
                    ? "delay of %d min is below the %d min threshold".formatted(delay.toMinutes(), rules.minFlightDelay().toMinutes())
                    : "status %s needs no action".formatted(f.status());
            return new NormalizationResult.Ignored(id, reason);
        }

        Disruption d = new Disruption(id, f.updateId(), DisruptionType.FLIGHT_DELAY, source, scope,
                delayLevel(delay), TimeWindow.of(f.scheduledDeparture(), f.estimatedDeparture()), delay,
                "%s %s-%s delayed %d min".formatted(flightNumber, f.origin(), f.destination(), delay.toMinutes()),
                f.reportedAt());
        return new NormalizationResult.Accepted(new NormalizedDisruption(d, flightDetails(f, (int) delay.toMinutes())));
    }

    private NormalizationResult weather(WeatherAlert w, DisruptionId id, DisruptionSource source, Instant now) {
        if (!w.expires().isAfter(now)) {
            return new NormalizationResult.Ignored(id, "alert expired at " + w.expires());
        }
        if (w.severity() == WeatherAlert.CapSeverity.MINOR && !w.closesAirport()) {
            return new NormalizationResult.Ignored(id, "minor weather alert without closure");
        }
        DisruptionType type = w.closesAirport() ? DisruptionType.AIRPORT_CLOSURE : DisruptionType.SEVERE_WEATHER;
        AlertLevel level = w.closesAirport() ? AlertLevel.CRITICAL : capLevel(w.severity());
        String description = w.headline().isBlank() ? "%s at %s".formatted(w.phenomenon(), w.location()) : w.headline();

        Disruption d = new Disruption(id, w.alertId(), type, source,
                ImpactKey.location(LocationCode.of(w.location())), level, TimeWindow.of(w.effective(), w.expires()),
                null, description, w.issuedAt());
        return new NormalizationResult.Accepted(new NormalizedDisruption(d,
                new DisruptionDetails.Weather(w.phenomenon().name(), w.headline(), w.windSpeedKph())));
    }

    private NormalizationResult supplier(SupplierStatusUpdate s, DisruptionId id, DisruptionSource source) {
        if (s.status() == SupplierStatusUpdate.Status.OPEN) {
            return new NormalizationResult.Ignored(id, "supplier %s reports OPEN".formatted(s.supplierId()));
        }
        Instant from = s.closedFrom() == null ? s.reportedAt() : s.closedFrom();
        Instant until = s.reopensAt() == null ? from.plus(rules.defaultSupplierClosure()) : s.reopensAt();
        TimeWindow window = TimeWindow.of(from, until);
        AlertLevel level = window.duration().compareTo(Duration.ofHours(24)) >= 0 ? AlertLevel.HIGH : AlertLevel.MODERATE;

        Disruption d = new Disruption(id, s.updateId(), DisruptionType.SUPPLIER_CLOSURE, source,
                ImpactKey.supplier(SupplierId.of(s.supplierId())), level, window, null,
                "%s %s closed%s".formatted(s.supplierType(), s.supplierId(), s.reason().isBlank() ? "" : ": " + s.reason()),
                s.reportedAt());
        return new NormalizationResult.Accepted(new NormalizedDisruption(d,
                new DisruptionDetails.Supplier(s.supplierId(), s.supplierType(), s.reason(), s.reopensAt())));
    }

    /** Delay to alert level: under 1h LOW, under 2h MODERATE, under 4h HIGH, otherwise CRITICAL. */
    static AlertLevel delayLevel(Duration delay) {
        long minutes = delay.toMinutes();
        if (minutes < 60) {
            return AlertLevel.LOW;
        }
        if (minutes < 120) {
            return AlertLevel.MODERATE;
        }
        return minutes < 240 ? AlertLevel.HIGH : AlertLevel.CRITICAL;
    }

    /** CAP severity maps one to one onto the four alert levels. */
    static AlertLevel capLevel(WeatherAlert.CapSeverity severity) {
        return switch (severity) {
            case MINOR -> AlertLevel.LOW;
            case MODERATE -> AlertLevel.MODERATE;
            case SEVERE -> AlertLevel.HIGH;
            case EXTREME -> AlertLevel.CRITICAL;
        };
    }

    private static DisruptionDetails.Flight flightDetails(FlightStatusUpdate f, int delayMinutes) {
        return new DisruptionDetails.Flight(f.flightNumber(), f.origin(), f.destination(),
                f.scheduledDeparture(), f.estimatedDeparture(), delayMinutes);
    }
}
