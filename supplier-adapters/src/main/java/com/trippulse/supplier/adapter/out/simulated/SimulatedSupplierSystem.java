package com.trippulse.supplier.adapter.out.simulated;

import com.trippulse.supplier.application.port.out.SupplierSystem;
import com.trippulse.supplier.domain.AlternativesQuery;
import com.trippulse.supplier.domain.Cancellation;
import com.trippulse.supplier.domain.Hold;
import com.trippulse.supplier.domain.HoldPlacement;
import com.trippulse.supplier.domain.Inventory;
import com.trippulse.supplier.domain.Offer;
import com.trippulse.supplier.domain.SupplierType;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Stands in for a real supplier system of one type. Availability comes from the deterministic
 * {@link Inventory}; holds live in a {@link HoldBook}; {@link ChaosControl} injects outages,
 * random failures and latency before any work is done.
 */
public final class SimulatedSupplierSystem implements SupplierSystem {

    private final SupplierType type;
    private final Inventory inventory;
    private final ChaosControl chaos;
    private final Clock clock;
    private final Duration holdTtl;
    private final HoldBook book;

    public SimulatedSupplierSystem(SupplierType type, Inventory inventory, ChaosControl chaos, Clock clock, Duration holdTtl) {
        this.type = Objects.requireNonNull(type, "type");
        this.inventory = inventory;
        this.chaos = chaos;
        this.clock = clock;
        this.holdTtl = holdTtl;
        this.book = new HoldBook(type);
    }

    @Override
    public SupplierType type() {
        return type;
    }

    @Override
    public List<Offer> search(AlternativesQuery query) {
        chaos.strike(type, "search");
        int capacity = inventory.capacity(type);
        return inventory.search(query).stream()
                .filter(offer -> book.used(offer.offerId()) < capacity)
                .toList();
    }

    @Override
    public HoldPlacement placeHold(String offerId, String bookingId, String idempotencyKey) {
        chaos.strike(type, "hold");
        Offer offer = inventory.resolve(type, offerId, clock.instant());
        return book.place(offer, inventory.capacity(type), bookingId, idempotencyKey, clock.instant(), holdTtl);
    }

    @Override
    public Hold confirm(String holdId) {
        chaos.strike(type, "confirm");
        return book.confirm(holdId, clock.instant());
    }

    @Override
    public Hold release(String holdId) {
        chaos.strike(type, "release");
        return book.release(holdId, clock.instant());
    }

    @Override
    public Hold hold(String holdId) {
        chaos.strike(type, "get");
        return book.get(holdId);
    }

    @Override
    public Cancellation cancelReservation(String reference) {
        chaos.strike(type, "cancel");
        return book.cancel(reference, clock.instant());
    }

    /** Expires overdue holds. Called by a scheduler; never subject to chaos. */
    public int expireHolds() {
        return book.expire(clock.instant());
    }

    int holdCount() {
        return book.size();
    }
}
