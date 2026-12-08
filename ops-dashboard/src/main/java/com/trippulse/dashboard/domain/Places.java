package com.trippulse.dashboard.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Where a disruption is, for the map. Events carry codes, not coordinates: a location alert names
 * its airport ({@code LOC:FCO}), a flight update its origin and destination, and supplier ids in
 * the demo world embed the airport they serve ({@code TOUR-FCO-COLOSSEUM}, {@code COACH-BCN}).
 * A code outside the table is simply not drawn; the disruption still appears in the list.
 */
public final class Places {

    private static final Map<String, Place> AIRPORTS = Map.ofEntries(
            airport("LHR", "London Heathrow", 51.4700, -0.4543),
            airport("LGW", "London Gatwick", 51.1537, -0.1821),
            airport("CDG", "Paris Charles de Gaulle", 49.0097, 2.5479),
            airport("ORY", "Paris Orly", 48.7262, 2.3652),
            airport("FRA", "Frankfurt", 50.0379, 8.5622),
            airport("MUC", "Munich", 48.3537, 11.7750),
            airport("AMS", "Amsterdam Schiphol", 52.3105, 4.7683),
            airport("MAD", "Madrid Barajas", 40.4983, -3.5676),
            airport("BCN", "Barcelona El Prat", 41.2974, 2.0833),
            airport("LIS", "Lisbon", 38.7742, -9.1342),
            airport("FCO", "Rome Fiumicino", 41.8003, 12.2389),
            airport("MXP", "Milan Malpensa", 45.6301, 8.7255),
            airport("ATH", "Athens", 37.9364, 23.9445),
            airport("ZRH", "Zurich", 47.4582, 8.5555),
            airport("VIE", "Vienna", 48.1103, 16.5697),
            airport("DUB", "Dublin", 53.4264, -6.2499));

    private static final Pattern TOKEN = Pattern.compile("[-:_./]");

    private Places() {
    }

    public static Optional<Place> airport(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(AIRPORTS.get(code.trim().toUpperCase(Locale.ROOT)));
    }

    /**
     * @param scopeType   FLIGHT, LOCATION or SUPPLIER
     * @param key         the impact key (FLT:..., LOC:..., SUP:...)
     * @param origin      flight origin, if the event had flight details
     * @param destination flight destination, if the event had flight details
     */
    public static List<Place> forDisruption(String scopeType, String key, String origin, String destination) {
        List<Place> places = new ArrayList<>(2);
        switch (scopeType == null ? "" : scopeType) {
            case "FLIGHT" -> {
                airport(origin).ifPresent(places::add);
                airport(destination).filter(p -> !places.contains(p)).ifPresent(places::add);
            }
            case "LOCATION" -> airport(stripPrefix(key)).ifPresent(places::add);
            case "SUPPLIER" -> firstAirportIn(stripPrefix(key)).ifPresent(places::add);
            default -> {
            }
        }
        return List.copyOf(places);
    }

    private static Optional<Place> firstAirportIn(String text) {
        if (text == null) {
            return Optional.empty();
        }
        for (String token : TOKEN.split(text)) {
            Optional<Place> place = airport(token);
            if (place.isPresent()) {
                return place;
            }
        }
        return Optional.empty();
    }

    private static String stripPrefix(String key) {
        if (key == null) {
            return null;
        }
        int colon = key.indexOf(':');
        return colon < 0 ? key : key.substring(colon + 1);
    }

    private static Map.Entry<String, Place> airport(String code, String name, double lat, double lon) {
        return Map.entry(code, new Place(code, name, lat, lon));
    }
}
