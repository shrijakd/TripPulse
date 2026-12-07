package com.trippulse.orchestrator.adapter.out.supplier;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.shared.TimeWindow;
import com.trippulse.orchestrator.application.port.out.SupplierGateway;
import com.trippulse.orchestrator.application.port.out.SupplierRejectedException;
import com.trippulse.orchestrator.application.port.out.SupplierRejectedException.Reason;
import com.trippulse.orchestrator.application.port.out.SupplierUnavailableException;
import com.trippulse.orchestrator.domain.Candidate;
import com.trippulse.orchestrator.domain.ChangePlanner;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Calls supplier-adapters over HTTP and turns its status codes back into the saga's vocabulary:
 * 409/404 = business "no" ({@link SupplierRejectedException}), 503/5xx/429/timeouts = try later
 * ({@link SupplierUnavailableException}, honouring Retry-After).
 *
 * <p>No retries here: supplier-adapters already retries quick blips behind its circuit breakers,
 * and the saga retries durably with backoff. A third layer would only multiply load during an outage.
 */
public final class HttpSupplierGateway implements SupplierGateway {

    private final RestClient http;
    private final ObjectMapper mapper = new ObjectMapper();

    public HttpSupplierGateway(RestClient http) {
        this.http = http;
    }

    record OfferView(String offerId, String supplierId, String name, Instant start, Instant end) {
    }

    record AlternativesView(List<OfferView> offers) {
    }

    record HoldView(String holdId, String status, String confirmationReference) {
    }

    @Override
    public List<Candidate> findAlternatives(ChangePlanner.Search s, int limit) {
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("locationCode", s.locationCode());
        body.put("preferredSupplierId", s.preferredSupplierId());
        body.put("desiredStart", s.desiredStart());
        body.put("desiredEnd", s.desiredEnd());
        body.put("earliestStart", s.earliestStart());
        body.put("latestStart", s.latestStart());
        body.put("limit", limit);
        AlternativesView view = call(() -> http.post()
                .uri("/api/v1/suppliers/{type}/alternatives", path(s.type()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(AlternativesView.class));
        if (view == null || view.offers() == null) {
            return List.of();
        }
        return view.offers().stream()
                .map(o -> new Candidate(o.offerId(), o.supplierId(), o.name(), new TimeWindow(o.start(), o.end())))
                .toList();
    }

    @Override
    public String placeHold(ItemType type, String offerId, String bookingId, String idempotencyKey) {
        HoldView hold = call(() -> http.post()
                .uri("/api/v1/suppliers/{type}/holds", path(type))
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("offerId", offerId, "bookingId", bookingId))
                .retrieve()
                .body(HoldView.class));
        return require(hold, "hold").holdId();
    }

    @Override
    public String confirm(ItemType type, String holdId) {
        HoldView hold = call(() -> http.post()
                .uri("/api/v1/suppliers/{type}/holds/{holdId}/confirm", path(type), holdId)
                .retrieve()
                .body(HoldView.class));
        return require(hold, "confirmation").confirmationReference();
    }

    @Override
    public void release(ItemType type, String holdId) {
        call(() -> http.delete()
                .uri("/api/v1/suppliers/{type}/holds/{holdId}", path(type), holdId)
                .retrieve()
                .toBodilessEntity());
    }

    @Override
    public void cancelReservation(ItemType type, String reference) {
        call(() -> http.post()
                .uri("/api/v1/suppliers/{type}/reservations/{reference}/cancellation", path(type), reference)
                .retrieve()
                .toBodilessEntity());
    }

    private <T> T call(Supplier<T> request) {
        try {
            return request.get();
        } catch (RestClientResponseException e) {
            throw translate(e);
        } catch (ResourceAccessException e) {
            throw new SupplierUnavailableException("supplier-adapters unreachable: " + e.getMessage(), Duration.ofSeconds(1), e);
        } catch (RestClientException e) {
            throw new SupplierUnavailableException("supplier call failed: " + e.getMessage(), Duration.ofSeconds(1), e);
        }
    }

    private RuntimeException translate(RestClientResponseException e) {
        HttpStatusCode status = e.getStatusCode();
        String reason = problemField(e, "reason");
        String detail = problemField(e, "detail");
        String message = (detail == null ? e.getStatusText() : detail) + " (" + status.value() + (reason == null ? "" : " " + reason) + ")";
        if (status.value() == 409) {
            return new SupplierRejectedException("HOLD_NOT_ACTIVE".equals(reason) ? Reason.HOLD_NOT_ACTIVE : Reason.OFFER_UNAVAILABLE, message);
        }
        if (status.value() == 404) {
            return new SupplierRejectedException(Reason.UNKNOWN_HOLD, message);
        }
        if (status.is5xxServerError() || status.value() == 429 || status.value() == 408) {
            return new SupplierUnavailableException(message, retryAfter(e.getResponseHeaders()), e);
        }
        return new SupplierRejectedException(Reason.OTHER, message);
    }

    private String problemField(RestClientResponseException e, String field) {
        try {
            JsonNode node = mapper.readTree(e.getResponseBodyAsString());
            return node != null && node.hasNonNull(field) ? node.get(field).asText() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Duration retryAfter(HttpHeaders headers) {
        String value = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        if (value == null) {
            return Duration.ofSeconds(1);
        }
        try {
            return Duration.ofSeconds(Math.max(1, Long.parseLong(value.trim())));
        } catch (NumberFormatException ignored) {
            return Duration.ofSeconds(1);
        }
    }

    private static <T> T require(T value, String what) {
        if (value == null) {
            throw new SupplierUnavailableException("empty " + what + " response from supplier-adapters", Duration.ofSeconds(1), null);
        }
        return value;
    }

    static String path(ItemType type) {
        if (type == ItemType.FLIGHT) {
            throw new IllegalArgumentException("flights are not rebooked through supplier-adapters");
        }
        return type.name().toLowerCase(Locale.ROOT);
    }
}
