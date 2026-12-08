package com.trippulse.dashboard.domain;

/** A point on the network map: an airport, by IATA code. */
public record Place(String code, String name, double lat, double lon) {
}
