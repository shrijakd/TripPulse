package com.trippulse.ingestion.domain.normalize;

import com.trippulse.domain.shared.Preconditions;

import java.time.Duration;

/**
 * Tunable thresholds for normalisation.
 *
 * @param minFlightDelay          delays shorter than this are noise (airlines report 5-10 min slips
 *                                constantly) and are ignored
 * @param cancellationWindow      how long a cancellation is considered "in effect" from scheduled departure
 * @param defaultSupplierClosure  assumed length of an "until further notice" supplier closure
 */
public record FeedRules(Duration minFlightDelay, Duration cancellationWindow, Duration defaultSupplierClosure) {

    public static final FeedRules DEFAULTS =
            new FeedRules(Duration.ofMinutes(15), Duration.ofHours(24), Duration.ofHours(24));

    public FeedRules {
        Preconditions.requireNonNull(minFlightDelay, "minFlightDelay");
        Preconditions.requireNonNull(cancellationWindow, "cancellationWindow");
        Preconditions.requireNonNull(defaultSupplierClosure, "defaultSupplierClosure");
        Preconditions.require(minFlightDelay.isPositive(), "minFlightDelay must be positive");
        Preconditions.require(cancellationWindow.isPositive(), "cancellationWindow must be positive");
        Preconditions.require(defaultSupplierClosure.isPositive(), "defaultSupplierClosure must be positive");
    }
}
