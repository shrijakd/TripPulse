package com.trippulse.supplier.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Inventory reserved for one booking, for a limited time, until confirmed or released.
 *
 * @param confirmationReference set once confirmed: the new reservation reference
 */
public record Hold(String holdId, Offer offer, String bookingId, String idempotencyKey, HoldStatus status,
                   Instant createdAt, Instant expiresAt, String confirmationReference, Instant updatedAt) {

    public Hold {
        Objects.requireNonNull(holdId, "holdId");
        Objects.requireNonNull(offer, "offer");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        bookingId = bookingId == null ? "" : bookingId;
        updatedAt = updatedAt == null ? createdAt : updatedAt;
    }

    public Hold withStatus(HoldStatus next, Instant at) {
        return new Hold(holdId, offer, bookingId, idempotencyKey, next, createdAt, expiresAt, confirmationReference, at);
    }

    public Hold confirmed(String reference, Instant at) {
        return new Hold(holdId, offer, bookingId, idempotencyKey, HoldStatus.CONFIRMED, createdAt, expiresAt, reference, at);
    }

    public SupplierType type() {
        return offer.type();
    }
}
