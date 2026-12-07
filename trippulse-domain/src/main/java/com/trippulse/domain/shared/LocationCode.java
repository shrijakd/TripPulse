package com.trippulse.domain.shared;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A location expressed as a three-letter IATA code (airport or metropolitan area).
 *
 * <p>Design note: every supplier location (hotel, tour meeting point, coach pickup) is normalised to
 * its nearest IATA metro code. That lets a single weather alert or airport closure keyed by "LHR"
 * fan out to every booking item in that area with one key lookup, instead of geo-radius queries.
 * The trade-off is coarse precision, which is acceptable for disruption triage.
 */
public record LocationCode(String value) {

    private static final Pattern IATA = Pattern.compile("^[A-Z]{3}$");

    public LocationCode {
        Preconditions.requireNonNull(value, "locationCode");
        value = value.strip().toUpperCase(Locale.ROOT);
        Preconditions.require(IATA.matcher(value).matches(),
                "locationCode must be a 3-letter IATA code but was '" + value + "'");
    }

    public static LocationCode of(String value) {
        return new LocationCode(value);
    }

    @Override
    public String toString() {
        return value;
    }
}
