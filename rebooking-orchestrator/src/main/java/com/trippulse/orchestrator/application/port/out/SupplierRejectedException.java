package com.trippulse.orchestrator.application.port.out;

import java.util.Objects;

/** The supplier answered no. Retrying the same request will not help. */
public class SupplierRejectedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public enum Reason {
        /** Sold out or no longer valid: try the next candidate. */
        OFFER_UNAVAILABLE,
        /** The hold expired or was released. */
        HOLD_NOT_ACTIVE,
        /** The supplier does not know the hold. */
        UNKNOWN_HOLD,
        /** Any other refusal (bad request, idempotency conflict). */
        OTHER
    }

    private final Reason reason;

    public SupplierRejectedException(Reason reason, String message) {
        super(message);
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public Reason reason() {
        return reason;
    }
}
