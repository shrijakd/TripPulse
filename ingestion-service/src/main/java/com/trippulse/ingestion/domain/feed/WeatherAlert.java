package com.trippulse.ingestion.domain.feed;

import com.trippulse.domain.shared.LocationCode;
import com.trippulse.domain.shared.Preconditions;

import java.time.Instant;

/**
 * A weather warning, shaped after the Common Alerting Protocol (CAP) that national weather
 * services publish: severity Minor/Moderate/Severe/Extreme and an effective-to-expires window.
 *
 * @param closesAirport set when the alert comes with an airport closure notice (NOTAM)
 */
public record WeatherAlert(
        String alertId,
        String location,
        Phenomenon phenomenon,
        CapSeverity severity,
        Instant effective,
        Instant expires,
        String headline,
        Integer windSpeedKph,
        boolean closesAirport,
        Instant issuedAt) implements FeedMessage {

    public enum Phenomenon { STORM, SNOW, FOG, HEAT, FLOOD, HURRICANE, OTHER }

    public enum CapSeverity { MINOR, MODERATE, SEVERE, EXTREME }

    public WeatherAlert {
        Preconditions.requireNonBlank(alertId, "alertId");
        location = LocationCode.of(location).value();
        phenomenon = phenomenon == null ? Phenomenon.OTHER : phenomenon;
        Preconditions.requireNonNull(severity, "severity");
        Preconditions.requireNonNull(effective, "effective");
        Preconditions.requireNonNull(expires, "expires");
        Preconditions.require(expires.isAfter(effective), "expires must be after effective");
        headline = headline == null ? "" : headline;
        Preconditions.require(windSpeedKph == null || windSpeedKph >= 0, "windSpeedKph must be >= 0");
        Preconditions.requireNonNull(issuedAt, "issuedAt");
    }

    @Override
    public String sourceEventId() {
        return alertId;
    }
}
