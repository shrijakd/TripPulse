package com.trippulse.domain.disruption;

/** Where a disruption signal came from. Used for provenance and per-feed trust rules. */
public enum DisruptionSource {
    FLIGHT_STATUS_FEED,
    WEATHER_FEED,
    SUPPLIER_FEED,
    SIMULATOR,
    MANUAL
}
