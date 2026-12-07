package com.trippulse.supplier.application;

import com.trippulse.supplier.application.port.in.SupplierOperations;
import com.trippulse.supplier.application.port.out.SupplierMetrics;
import com.trippulse.supplier.application.port.out.SupplierSystem;
import com.trippulse.supplier.domain.AlternativesQuery;
import com.trippulse.supplier.domain.Cancellation;
import com.trippulse.supplier.domain.Hold;
import com.trippulse.supplier.domain.HoldPlacement;
import com.trippulse.supplier.domain.Offer;
import com.trippulse.supplier.domain.SupplierRejectedException;
import com.trippulse.supplier.domain.SupplierType;
import com.trippulse.supplier.domain.SupplierUnavailableException;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Routes each request to the right supplier system and records how it went. The systems it is
 * given are already wrapped in circuit breakers, retries and bulkheads (see the resilience adapter),
 * so this class stays free of any resilience library.
 */
public final class SupplierService implements SupplierOperations {

    private final Map<SupplierType, SupplierSystem> systems = new EnumMap<>(SupplierType.class);
    private final SupplierMetrics metrics;

    public SupplierService(List<SupplierSystem> systems, SupplierMetrics metrics) {
        systems.forEach(s -> this.systems.put(s.type(), s));
        for (SupplierType type : SupplierType.values()) {
            if (!this.systems.containsKey(type)) {
                throw new IllegalArgumentException("no supplier system for " + type);
            }
        }
        this.metrics = metrics;
    }

    @Override
    public List<Offer> alternatives(AlternativesQuery query) {
        return call(query.type(), "search", () -> systems.get(query.type()).search(query));
    }

    @Override
    public HoldPlacement placeHold(SupplierType type, String offerId, String bookingId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 200) {
            throw new IllegalArgumentException("Idempotency-Key header is required (1-200 characters)");
        }
        return call(type, "hold", () -> systems.get(type).placeHold(offerId, bookingId, idempotencyKey));
    }

    @Override
    public Hold confirm(SupplierType type, String holdId) {
        return call(type, "confirm", () -> systems.get(type).confirm(holdId));
    }

    @Override
    public Hold release(SupplierType type, String holdId) {
        return call(type, "release", () -> systems.get(type).release(holdId));
    }

    @Override
    public Hold hold(SupplierType type, String holdId) {
        return call(type, "get", () -> systems.get(type).hold(holdId));
    }

    @Override
    public Cancellation cancelReservation(SupplierType type, String reference) {
        if (reference == null || reference.isBlank()) {
            throw new IllegalArgumentException("reservation reference must not be blank");
        }
        return call(type, "cancel", () -> systems.get(type).cancelReservation(reference));
    }

    private <T> T call(SupplierType type, String operation, Supplier<T> call) {
        long started = System.nanoTime();
        String outcome = "ok";
        try {
            return call.get();
        } catch (SupplierRejectedException e) {
            outcome = "rejected";
            throw e;
        } catch (SupplierUnavailableException e) {
            outcome = e.reason().name().toLowerCase(Locale.ROOT);
            throw e;
        } finally {
            metrics.call(type, operation, outcome, Duration.ofNanos(System.nanoTime() - started));
        }
    }
}
