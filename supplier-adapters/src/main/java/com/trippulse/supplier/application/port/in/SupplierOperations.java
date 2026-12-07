package com.trippulse.supplier.application.port.in;

import com.trippulse.supplier.domain.AlternativesQuery;
import com.trippulse.supplier.domain.Cancellation;
import com.trippulse.supplier.domain.Hold;
import com.trippulse.supplier.domain.HoldPlacement;
import com.trippulse.supplier.domain.Offer;
import com.trippulse.supplier.domain.SupplierType;

import java.util.List;

/** What the REST API offers callers such as the rebooking orchestrator. */
public interface SupplierOperations {

    List<Offer> alternatives(AlternativesQuery query);

    HoldPlacement placeHold(SupplierType type, String offerId, String bookingId, String idempotencyKey);

    Hold confirm(SupplierType type, String holdId);

    Hold release(SupplierType type, String holdId);

    Hold hold(SupplierType type, String holdId);

    Cancellation cancelReservation(SupplierType type, String reference);
}
