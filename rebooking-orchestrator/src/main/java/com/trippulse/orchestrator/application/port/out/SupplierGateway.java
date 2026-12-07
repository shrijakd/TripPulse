package com.trippulse.orchestrator.application.port.out;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.orchestrator.domain.Candidate;
import com.trippulse.orchestrator.domain.ChangePlanner;

import java.util.List;

/**
 * The supplier-adapters service, seen from the saga. Every method throws
 * {@link SupplierUnavailableException} (retry later) or {@link SupplierRejectedException} (no).
 * Writes are idempotent on the supplier side, so a retried step never double-books.
 */
public interface SupplierGateway {

    List<Candidate> findAlternatives(ChangePlanner.Search search, int limit);

    /** @return the hold id */
    String placeHold(ItemType type, String offerId, String bookingId, String idempotencyKey);

    /** @return the new reservation's reference */
    String confirm(ItemType type, String holdId);

    void release(ItemType type, String holdId);

    void cancelReservation(ItemType type, String reference);
}
