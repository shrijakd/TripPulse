package com.trippulse.supplier.domain;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The simulated suppliers' availability. <b>Deterministic</b>: the same question always gets the
 * same answer, on every replica and after every restart, which makes demos and tests repeatable.
 *
 * <ul>
 *   <li>Hotels: one stay per hotel, from the later of desired start and earliest start, to the
 *       original check-out.</li>
 *   <li>Tours, guides, coaches: slots of the original duration every {@code slotStep}, from the
 *       earliest start (rounded up to the step) to the latest start.</li>
 *   <li>A slot is sold out when a hash of (supplier, start) falls below {@code soldOutPercent}.</li>
 *   <li>The preferred (original) supplier's offers come first, then competitors, each earliest first.</li>
 * </ul>
 */
public final class Inventory {

    private final SupplierCatalog catalog;
    private final int soldOutPercent;
    private final Duration slotStep;
    private final int maxSlotsPerSupplier;
    private final Map<SupplierType, Integer> capacity;

    public Inventory(SupplierCatalog catalog, int soldOutPercent, Duration slotStep, int maxSlotsPerSupplier,
                     Map<SupplierType, Integer> capacity) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        if (soldOutPercent < 0 || soldOutPercent > 100) {
            throw new IllegalArgumentException("soldOutPercent must be 0..100");
        }
        if (slotStep.isNegative() || slotStep.isZero()) {
            throw new IllegalArgumentException("slotStep must be positive");
        }
        this.soldOutPercent = soldOutPercent;
        this.slotStep = slotStep;
        this.maxSlotsPerSupplier = maxSlotsPerSupplier;
        this.capacity = Map.copyOf(capacity);
    }

    public List<Offer> search(AlternativesQuery q) {
        Map<String, String> candidates = new LinkedHashMap<>();
        if (!q.preferredSupplierId().isEmpty()) {
            candidates.put(q.preferredSupplierId(), catalog.name(q.preferredSupplierId()).orElse(q.preferredSupplierId()));
        }
        catalog.suppliers(q.locationCode(), q.type()).forEach(s -> candidates.putIfAbsent(s.id(), s.name()));

        List<Offer> offers = new ArrayList<>();
        for (Map.Entry<String, String> supplier : candidates.entrySet()) {
            for (Window w : windows(q)) {
                if (offers.size() == q.limit()) {
                    return offers;
                }
                if (!soldOut(supplier.getKey(), w.start())) {
                    offers.add(Offer.of(q.type(), supplier.getKey(), supplier.getValue(), q.locationCode(), w.start(), w.end()));
                }
            }
        }
        return offers;
    }

    /**
     * Re-checks an offer id against current availability. Used when a hold names an offer: the id is
     * self-describing, so no lookup table is needed.
     *
     * @throws SupplierRejectedException OFFER_UNAVAILABLE when the slot is sold out or the id is
     *                                   malformed or for another supplier type
     */
    public Offer resolve(SupplierType type, String offerId, Instant now) {
        Offer.Key key;
        try {
            key = Offer.decode(offerId);
        } catch (IllegalArgumentException e) {
            throw new SupplierRejectedException(SupplierRejectedException.Kind.OFFER_UNAVAILABLE, "unknown offer " + offerId);
        }
        if (key.type() != type) {
            throw new SupplierRejectedException(SupplierRejectedException.Kind.OFFER_UNAVAILABLE,
                    "offer is for " + key.type().key() + ", not " + type.key());
        }
        if (!key.start().isAfter(now.minus(Duration.ofHours(1)))) {
            throw new SupplierRejectedException(SupplierRejectedException.Kind.OFFER_UNAVAILABLE, "offer has already started");
        }
        if (soldOut(key.supplierId(), key.start())) {
            throw new SupplierRejectedException(SupplierRejectedException.Kind.OFFER_UNAVAILABLE, "offer is sold out");
        }
        String name = catalog.name(key.supplierId()).orElse(key.supplierId());
        return Offer.of(type, key.supplierId(), name, key.locationCode(), key.start(), key.end());
    }

    /** How many holds one offer can take. */
    public int capacity(SupplierType type) {
        return capacity.getOrDefault(type, 10);
    }

    boolean soldOut(String supplierId, Instant start) {
        if (soldOutPercent == 0) {
            return false;
        }
        return Math.floorMod(mix(supplierId + "@" + start.getEpochSecond()), 100) < soldOutPercent;
    }

    private List<Window> windows(AlternativesQuery q) {
        if (q.type() == SupplierType.HOTEL) {
            Instant start = later(q.desiredStart(), q.earliestStart());
            return start.isBefore(q.desiredEnd()) ? List.of(new Window(start, q.desiredEnd())) : List.of();
        }
        Duration duration = q.desiredDuration();
        List<Window> windows = new ArrayList<>();
        Instant t = ceil(later(q.desiredStart(), q.earliestStart()));
        while (!t.isAfter(q.latestStart()) && windows.size() < maxSlotsPerSupplier) {
            windows.add(new Window(t, t.plus(duration)));
            t = t.plus(slotStep);
        }
        return windows;
    }

    private Instant ceil(Instant t) {
        long step = slotStep.getSeconds();
        long s = t.getEpochSecond();
        long rounded = Math.floorDiv(s + step - 1, step) * step;
        return Instant.ofEpochSecond(rounded);
    }

    private static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }

    /** FNV-1a: stable across JVMs, unlike String.hashCode's distribution in small ranges. */
    private static int mix(String s) {
        int h = 0x811c9dc5;
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            h ^= b;
            h *= 0x01000193;
        }
        return h;
    }

    private record Window(Instant start, Instant end) {
    }
}
