package com.trippulse.supplier.domain;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Which suppliers operate where. The simulated supplier world: it contains every supplier the demo
 * bookings use, plus at least one competitor per type and destination, so "replace with another
 * supplier" is always possible somewhere.
 *
 * <p>An unknown destination still gets two generated competitors per type, so any booking a test
 * or a feed invents can be rebooked.
 */
public final class SupplierCatalog {

    public record Supplier(String id, String name) {
    }

    private final Map<String, Map<SupplierType, List<Supplier>>> byLocation;
    private final Map<String, String> names = new HashMap<>();

    public SupplierCatalog(Map<String, Map<SupplierType, List<Supplier>>> byLocation) {
        this.byLocation = Map.copyOf(byLocation);
        byLocation.values().forEach(types -> types.values().forEach(list -> list.forEach(s -> names.put(s.id(), s.name()))));
    }

    /** Suppliers of a type at a location, in a stable order. */
    public List<Supplier> suppliers(String locationCode, SupplierType type) {
        String loc = locationCode.toUpperCase(Locale.ROOT);
        List<Supplier> known = byLocation.getOrDefault(loc, Map.of()).getOrDefault(type, List.of());
        if (!known.isEmpty()) {
            return known;
        }
        String label = type.key();
        return List.of(
                new Supplier(type.name().substring(0, 3) + "-" + loc + "-ALT1", "Alternative " + label + " " + loc + " 1"),
                new Supplier(type.name().substring(0, 3) + "-" + loc + "-ALT2", "Alternative " + label + " " + loc + " 2"));
    }

    public Optional<String> name(String supplierId) {
        return Optional.ofNullable(names.get(supplierId));
    }

    /** The world of the demo simulator (see ingestion-service DemoCatalog) plus competitors. */
    public static SupplierCatalog demo() {
        Map<String, Map<SupplierType, List<Supplier>>> world = new HashMap<>();
        world.put("FCO", types(
                List.of(s("HTL-FCO-COLOSSEO", "Hotel Colosseo"), s("HTL-FCO-TREVI", "Trevi Palace"),
                        s("HTL-FCO-NAVONA", "Navona Suites"), s("HTL-FCO-AVENTINO", "Aventino Garden Hotel")),
                List.of(s("TOUR-FCO-COLOSSEUM", "Colosseum Underground"), s("TOUR-FCO-VATICAN", "Vatican Museums Early Access"),
                        s("TOUR-FCO-TRASTEVERE", "Trastevere food walk")),
                List.of(s("GUIDE-FCO", "Rome walking guide"), s("GUIDE-FCO-INSIDER", "Roma Insider Guides")),
                List.of(s("COACH-FCO", "Fiumicino airport transfer"), s("COACH-FCO-EXPRESS", "Leonardo Express Coaches"))));
        world.put("BCN", types(
                List.of(s("HTL-BCN-RAMBLA", "Hotel Rambla"), s("HTL-BCN-GOTIC", "Gothic Quarter Inn"),
                        s("HTL-BCN-EIXAMPLE", "Eixample Rooms")),
                List.of(s("TOUR-BCN-SAGRADA", "Sagrada Familia guided visit"), s("TOUR-BCN-MONTJUIC", "Montjuic cable car and castle"),
                        s("TOUR-BCN-BORN", "El Born tapas trail")),
                List.of(s("GUIDE-BCN", "Barcelona old town guide"), s("GUIDE-BCN-GAUDI", "Gaudi Walks")),
                List.of(s("COACH-BCN", "El Prat airport transfer"), s("COACH-BCN-AEROBUS", "Aerobus Plus"))));
        world.put("ATH", types(
                List.of(s("HTL-ATH-PLAKA", "Plaka View Hotel"), s("HTL-ATH-SYNTAGMA", "Syntagma Grand")),
                List.of(s("TOUR-ATH-ACROPOLIS", "Acropolis at opening time"), s("TOUR-ATH-AGORA", "Ancient Agora walk")),
                List.of(s("GUIDE-ATH", "Athens history guide"), s("GUIDE-ATH-ODYSSEY", "Odyssey Guides")),
                List.of(s("COACH-ATH", "Athens airport transfer"), s("COACH-ATH-SHUTTLE", "Attica Shuttle"))));
        return new SupplierCatalog(world);
    }

    private static Map<SupplierType, List<Supplier>> types(List<Supplier> hotels, List<Supplier> tours,
                                                           List<Supplier> guides, List<Supplier> coaches) {
        Map<SupplierType, List<Supplier>> m = new EnumMap<>(SupplierType.class);
        m.put(SupplierType.HOTEL, new ArrayList<>(hotels));
        m.put(SupplierType.TOUR, new ArrayList<>(tours));
        m.put(SupplierType.GUIDE, new ArrayList<>(guides));
        m.put(SupplierType.COACH, new ArrayList<>(coaches));
        m.replaceAll((k, v) -> List.copyOf(v));
        return m;
    }

    private static Supplier s(String id, String name) {
        return new Supplier(id, name);
    }
}
