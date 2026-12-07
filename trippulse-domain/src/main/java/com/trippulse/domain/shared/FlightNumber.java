package com.trippulse.domain.shared;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An IATA flight designator in canonical form: 2-character carrier code, 4-digit zero-padded
 * number, optional operational suffix. "ba117", "BA 117" and "BA0117" all normalise to "BA0117".
 *
 * <p>Canonicalisation matters because flight numbers are a join key: the feed and the booking
 * system rarely format them the same way, and a missed join means a missed disruption.
 */
public record FlightNumber(String value) {

    private static final Pattern DESIGNATOR =
            Pattern.compile("^([A-Z0-9]{2})(\\d{1,4})([A-Z]?)$");

    public FlightNumber {
        Preconditions.requireNonNull(value, "flightNumber");
        value = canonicalise(value);
    }

    public static FlightNumber of(String value) {
        return new FlightNumber(value);
    }

    public String carrierCode() {
        return value.substring(0, 2);
    }

    private static String canonicalise(String raw) {
        String compact = raw.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        Matcher m = DESIGNATOR.matcher(compact);
        Preconditions.require(m.matches(), "invalid flight number '" + raw + "'");
        String carrier = m.group(1);
        Preconditions.require(carrier.chars().anyMatch(Character::isLetter),
                "carrier code must contain a letter: '" + raw + "'");
        return carrier + String.format(Locale.ROOT, "%04d", Integer.parseInt(m.group(2))) + m.group(3);
    }

    @Override
    public String toString() {
        return value;
    }
}
