package com.trippulse.domain.disruption;

/** How serious the source says the disruption is. Ordered from least to most serious. */
public enum AlertLevel {
    LOW,
    MODERATE,
    HIGH,
    CRITICAL;

    public boolean isAtLeast(AlertLevel other) {
        return compareTo(other) >= 0;
    }
}
