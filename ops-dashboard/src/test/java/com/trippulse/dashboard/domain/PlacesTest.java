package com.trippulse.dashboard.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PlacesTest {

    @Test
    void aFlightIsDrawnFromOriginToDestination() {
        assertThat(Places.forDisruption("FLIGHT", "FLT:BA0117:2026-12-07", "LHR", "FCO"))
                .extracting(Place::code).containsExactly("LHR", "FCO");
    }

    @Test
    void aLocationIsItsAirport() {
        assertThat(Places.forDisruption("LOCATION", "LOC:bcn", null, null)).extracting(Place::code).containsExactly("BCN");
    }

    @Test
    void aSupplierIsPlacedByTheAirportCodeInItsId() {
        assertThat(Places.forDisruption("SUPPLIER", "SUP:TOUR-FCO-COLOSSEUM", null, null))
                .extracting(Place::code).containsExactly("FCO");
    }

    @Test
    void unknownCodesAreSimplyNotDrawn() {
        assertThat(Places.forDisruption("LOCATION", "LOC:XYZ", null, null)).isEmpty();
        assertThat(Places.forDisruption("FLIGHT", "FLT:X", null, "JFK")).isEmpty();
        assertThat(Places.forDisruption(null, null, null, null)).isEmpty();
        assertThat(Places.forDisruption("FLIGHT", "FLT:X", "LHR", "LHR")).hasSize(1);
    }
}
