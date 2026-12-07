package com.trippulse.supplier.domain;

import java.util.Objects;

/**
 * The supplier answered, and the answer is no. A business outcome, not a fault: it is never retried
 * and never trips a circuit breaker (a sold-out tour says nothing about the operator's health).
 */
public class SupplierRejectedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public enum Kind {
        /** Sold out, or the offer is no longer valid. HTTP 409. */
        OFFER_UNAVAILABLE,
        /** The hold expired or was released, so it cannot be confirmed. HTTP 409. */
        HOLD_NOT_ACTIVE,
        /** No such hold. HTTP 404. */
        UNKNOWN_HOLD,
        /** The idempotency key was already used for a different request. HTTP 422. */
        IDEMPOTENCY_CONFLICT
    }

    private final Kind kind;

    public SupplierRejectedException(Kind kind, String message) {
        super(message);
        this.kind = Objects.requireNonNull(kind, "kind");
    }

    public Kind kind() {
        return kind;
    }
}
