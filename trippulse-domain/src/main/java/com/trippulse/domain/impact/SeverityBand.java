package com.trippulse.domain.impact;

/** Coarse buckets of the 0-100 severity score, used for routing, alerting and dashboards. */
public enum SeverityBand {
    LOW(0),
    MEDIUM(30),
    HIGH(60),
    CRITICAL(80);

    private final int lowerBound;

    SeverityBand(int lowerBound) {
        this.lowerBound = lowerBound;
    }

    public int lowerBound() {
        return lowerBound;
    }

    public static SeverityBand of(int score) {
        if (score < 0 || score > 100) {
            throw new IllegalArgumentException("score must be 0..100 but was " + score);
        }
        SeverityBand result = LOW;
        for (SeverityBand band : values()) {
            if (score >= band.lowerBound) {
                result = band;
            }
        }
        return result;
    }

    public boolean isAtLeast(SeverityBand other) {
        return compareTo(other) >= 0;
    }
}
