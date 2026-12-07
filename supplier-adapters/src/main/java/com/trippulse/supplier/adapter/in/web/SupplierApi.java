package com.trippulse.supplier.adapter.in.web;

import com.trippulse.supplier.application.port.in.ChaosSettings;
import com.trippulse.supplier.domain.Cancellation;
import com.trippulse.supplier.domain.Hold;
import com.trippulse.supplier.domain.Offer;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Request and response bodies of the supplier API. Kept apart from the domain records. */
final class SupplierApi {

    private SupplierApi() {
    }

    record AlternativesRequest(@NotBlank String locationCode, String preferredSupplierId,
                               @NotNull Instant desiredStart, @NotNull Instant desiredEnd,
                               Instant earliestStart, Instant latestStart,
                               @Min(1) @Max(50) Integer limit) {
    }

    record OfferView(String offerId, String type, String supplierId, String name, String locationCode,
                     Instant start, Instant end) {

        static OfferView of(Offer o) {
            return new OfferView(o.offerId(), o.type().key(), o.supplierId(), o.name(), o.locationCode(), o.start(), o.end());
        }
    }

    record AlternativesResponse(String type, int count, List<OfferView> offers) {
    }

    record HoldRequest(@NotBlank String offerId, String bookingId) {
    }

    record HoldView(String holdId, String type, String status, OfferView offer, String bookingId,
                    Instant createdAt, Instant expiresAt, String confirmationReference) {

        static HoldView of(Hold h) {
            return new HoldView(h.holdId(), h.type().key(), h.status().name(), OfferView.of(h.offer()), h.bookingId(),
                    h.createdAt(), h.expiresAt(), h.confirmationReference());
        }
    }

    record CancellationView(String type, String reference, String status, Instant cancelledAt) {

        static CancellationView of(Cancellation c) {
            return new CancellationView(c.type().key(), c.reference(), "CANCELLED", c.cancelledAt());
        }
    }

    record ChaosRequest(Boolean outage, @Min(0) @Max(1) Double failureRate, @Min(0) @Max(30_000) Long latencyMs,
                        List<String> operations) {

        ChaosSettings toSettings() {
            return new ChaosSettings(Boolean.TRUE.equals(outage), failureRate == null ? 0.0 : failureRate,
                    Duration.ofMillis(latencyMs == null ? 0 : latencyMs),
                    operations == null ? java.util.Set.of() : new java.util.HashSet<>(operations));
        }
    }

    record ChaosView(boolean outage, double failureRate, long latencyMs, List<String> operations) {

        static ChaosView of(ChaosSettings s) {
            return new ChaosView(s.outage(), s.failureRate(), s.latency().toMillis(),
                    s.operations().isEmpty() ? List.of("all") : s.operations().stream().sorted().toList());
        }
    }
}
