package com.trippulse.supplier.application.port.out;

import com.trippulse.supplier.domain.SupplierType;

import java.time.Duration;

/** What the adapter layer reports about supplier calls. */
public interface SupplierMetrics {

    /**
     * One call through the adapter.
     *
     * @param operation search, hold, confirm, release, get, cancel
     * @param outcome   ok, rejected, unavailable, circuit_open, bulkhead_full
     */
    void call(SupplierType type, String operation, String outcome, Duration duration);

    SupplierMetrics NOOP = (type, operation, outcome, duration) -> {
    };
}
