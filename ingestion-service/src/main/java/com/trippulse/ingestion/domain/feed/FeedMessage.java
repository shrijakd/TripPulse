package com.trippulse.ingestion.domain.feed;

/**
 * A raw message from an upstream feed, in that feed's own vocabulary (CAP severities, airline
 * status codes ...). Normalisation turns it into a {@code Disruption}.
 *
 * <p>These records validate themselves in their constructors, so the same types serve as HTTP
 * request bodies without tying the domain to a validation framework: a bad payload fails while
 * Jackson builds it and becomes a 400.
 */
public sealed interface FeedMessage permits FlightStatusUpdate, WeatherAlert, SupplierStatusUpdate {

    /** The upstream feed's identifier for this message. Same id = same message (replay). */
    String sourceEventId();
}
