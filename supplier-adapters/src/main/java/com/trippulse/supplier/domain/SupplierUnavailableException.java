package com.trippulse.supplier.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * The supplier could not answer: down, flaky, too slow, or shielded by an open circuit breaker.
 *
 * <p><b>Transient.</b> Worth retrying later, and every occurrence counts against the circuit
 * breaker. Contrast with {@link SupplierRejectedException}: a clear "no" that retrying will not change.
 */
public class SupplierUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public enum Reason {
        /** The supplier system is down (chaos outage, or a real outage). */
        OUTAGE,
        /** One call failed or timed out. */
        TRANSIENT,
        /** Our circuit breaker is open: we are not even calling the supplier. */
        CIRCUIT_OPEN,
        /** Too many concurrent calls to this supplier type. */
        BULKHEAD_FULL
    }

    private final SupplierType type;
    private final Reason reason;
    private final transient Duration retryAfter;

    public SupplierUnavailableException(SupplierType type, Reason reason, String message, Duration retryAfter) {
        super(message);
        this.type = Objects.requireNonNull(type, "type");
        this.reason = Objects.requireNonNull(reason, "reason");
        this.retryAfter = retryAfter == null ? Duration.ofSeconds(1) : retryAfter;
    }

    public SupplierType type() {
        return type;
    }

    public Reason reason() {
        return reason;
    }

    /** A hint for the caller. Never less than one second on the wire (Retry-After is in seconds). */
    public Duration retryAfter() {
        return retryAfter;
    }
}
