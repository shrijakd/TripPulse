package com.trippulse.supplier.application.port.out;

import com.trippulse.supplier.domain.AlternativesQuery;
import com.trippulse.supplier.domain.Cancellation;
import com.trippulse.supplier.domain.Hold;
import com.trippulse.supplier.domain.HoldPlacement;
import com.trippulse.supplier.domain.Offer;
import com.trippulse.supplier.domain.SupplierType;

import java.util.List;

/**
 * One external supplier system (all hotels, all tour operators ...). In production each would be
 * an HTTP or GDS client; locally it is simulated.
 *
 * <p>Every method may throw {@link com.trippulse.supplier.domain.SupplierUnavailableException}
 * (transient) or {@link com.trippulse.supplier.domain.SupplierRejectedException} (business "no").
 * Every write is idempotent, so callers can retry safely.
 */
public interface SupplierSystem {

    SupplierType type();

    List<Offer> search(AlternativesQuery query);

    /** Idempotent on {@code idempotencyKey}. */
    HoldPlacement placeHold(String offerId, String bookingId, String idempotencyKey);

    /** Idempotent: confirming a confirmed hold returns it unchanged. */
    Hold confirm(String holdId);

    /** Idempotent: releasing a released or expired hold returns it unchanged. */
    Hold release(String holdId);

    Hold hold(String holdId);

    /** Cancels an existing reservation by its reference. Idempotent. */
    Cancellation cancelReservation(String reference);
}
