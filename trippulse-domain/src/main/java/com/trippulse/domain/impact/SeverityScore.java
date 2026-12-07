package com.trippulse.domain.impact;

import com.trippulse.domain.shared.Preconditions;

import java.util.List;

/**
 * A 0-100 severity score with the factors that produced it.
 *
 * @param factors one entry per scoring rule that contributed, e.g. {@code "alert HIGH +10"}.
 *                Keeping the breakdown makes every score explainable to an agent or an auditor.
 */
public record SeverityScore(int value, SeverityBand band, List<String> factors) {

    public SeverityScore {
        Preconditions.require(value >= 0 && value <= 100, "score must be 0..100 but was " + value);
        Preconditions.requireNonNull(band, "band");
        Preconditions.require(band == SeverityBand.of(value), "band " + band + " does not match score " + value);
        factors = List.copyOf(factors);
    }

    public static SeverityScore of(int value, List<String> factors) {
        return new SeverityScore(value, SeverityBand.of(value), factors);
    }
}
