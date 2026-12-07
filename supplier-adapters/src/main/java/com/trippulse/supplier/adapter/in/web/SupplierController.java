package com.trippulse.supplier.adapter.in.web;

import com.trippulse.supplier.adapter.in.web.SupplierApi.AlternativesRequest;
import com.trippulse.supplier.adapter.in.web.SupplierApi.AlternativesResponse;
import com.trippulse.supplier.adapter.in.web.SupplierApi.CancellationView;
import com.trippulse.supplier.adapter.in.web.SupplierApi.HoldRequest;
import com.trippulse.supplier.adapter.in.web.SupplierApi.HoldView;
import com.trippulse.supplier.adapter.in.web.SupplierApi.OfferView;
import com.trippulse.supplier.application.port.in.SupplierOperations;
import com.trippulse.supplier.domain.AlternativesQuery;
import com.trippulse.supplier.domain.HoldPlacement;
import com.trippulse.supplier.domain.SupplierType;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * One API for every supplier type: {@code /api/v1/suppliers/{hotel|tour|guide|coach}/...}.
 *
 * <p>Status codes are the contract with the orchestrator:
 * 409 = business "no" (do not retry; pick another offer or compensate),
 * 503 + Retry-After = supplier unavailable or circuit open (retry later),
 * 404 = unknown hold (for a release: already gone, which is fine).
 */
@RestController
@RequestMapping("/api/v1/suppliers/{type}")
class SupplierController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String REPLAYED = "Idempotent-Replayed";

    private final SupplierOperations suppliers;

    SupplierController(SupplierOperations suppliers) {
        this.suppliers = suppliers;
    }

    @PostMapping("/alternatives")
    AlternativesResponse alternatives(@PathVariable String type, @Valid @RequestBody AlternativesRequest body) {
        SupplierType t = SupplierType.fromPath(type);
        AlternativesQuery query = new AlternativesQuery(t, body.locationCode(), body.preferredSupplierId(),
                body.desiredStart(), body.desiredEnd(), body.earliestStart(), body.latestStart(),
                body.limit() == null ? 10 : body.limit());
        var offers = suppliers.alternatives(query).stream().map(OfferView::of).toList();
        return new AlternativesResponse(t.key(), offers.size(), offers);
    }

    @PostMapping("/holds")
    ResponseEntity<HoldView> placeHold(@PathVariable String type,
                                       @RequestHeader(IDEMPOTENCY_KEY) String idempotencyKey,
                                       @Valid @RequestBody HoldRequest body) {
        SupplierType t = SupplierType.fromPath(type);
        HoldPlacement placement = suppliers.placeHold(t, body.offerId(), body.bookingId(), idempotencyKey);
        HoldView view = HoldView.of(placement.hold());
        if (placement.replayed()) {
            return ResponseEntity.ok().header(REPLAYED, "true").body(view);
        }
        return ResponseEntity.created(URI.create("/api/v1/suppliers/" + t.key() + "/holds/" + view.holdId())).body(view);
    }

    @GetMapping("/holds/{holdId}")
    HoldView hold(@PathVariable String type, @PathVariable String holdId) {
        return HoldView.of(suppliers.hold(SupplierType.fromPath(type), holdId));
    }

    @PostMapping("/holds/{holdId}/confirm")
    HoldView confirm(@PathVariable String type, @PathVariable String holdId) {
        return HoldView.of(suppliers.confirm(SupplierType.fromPath(type), holdId));
    }

    /** Releases a hold, or cancels a confirmed one (saga compensation). Idempotent. */
    @DeleteMapping("/holds/{holdId}")
    HoldView release(@PathVariable String type, @PathVariable String holdId) {
        return HoldView.of(suppliers.release(SupplierType.fromPath(type), holdId));
    }

    /** Cancels an existing reservation, e.g. the original booking once its replacement is confirmed. */
    @PostMapping("/reservations/{reference}/cancellation")
    CancellationView cancel(@PathVariable String type, @PathVariable String reference) {
        return CancellationView.of(suppliers.cancelReservation(SupplierType.fromPath(type), reference));
    }
}
