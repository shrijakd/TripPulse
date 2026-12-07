package com.trippulse.ingestion.config;

import com.trippulse.ingestion.domain.normalize.FeedRules;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * {@code trippulse.ingestion.*}. Missing values fall back to defaults that are safe for local runs.
 */
@ConfigurationProperties("trippulse.ingestion")
public record IngestionProperties(
        Duration minFlightDelay,
        Duration cancellationWindow,
        Duration defaultSupplierClosure,
        Duration replayGuardTtl,
        Duration publishTimeout,
        Poller poller) {

    public IngestionProperties {
        minFlightDelay = orDefault(minFlightDelay, FeedRules.DEFAULTS.minFlightDelay());
        cancellationWindow = orDefault(cancellationWindow, FeedRules.DEFAULTS.cancellationWindow());
        defaultSupplierClosure = orDefault(defaultSupplierClosure, FeedRules.DEFAULTS.defaultSupplierClosure());
        replayGuardTtl = orDefault(replayGuardTtl, Duration.ofHours(24));
        publishTimeout = orDefault(publishTimeout, Duration.ofSeconds(10));
        poller = poller == null ? new Poller(null) : poller;
    }

    public FeedRules feedRules() {
        return new FeedRules(minFlightDelay, cancellationWindow, defaultSupplierClosure);
    }

    public record Poller(FlightStatus flightStatus) {
        public Poller {
            flightStatus = flightStatus == null ? new FlightStatus(false, null) : flightStatus;
        }
    }

    /** The interval itself is read by {@code @Scheduled} from the same property tree. */
    public record FlightStatus(boolean enabled, String url) {
    }

    private static Duration orDefault(Duration value, Duration fallback) {
        return value == null ? fallback : value;
    }
}
