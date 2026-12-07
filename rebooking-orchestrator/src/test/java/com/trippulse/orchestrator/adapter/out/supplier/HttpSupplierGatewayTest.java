package com.trippulse.orchestrator.adapter.out.supplier;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.orchestrator.application.port.out.SupplierRejectedException;
import com.trippulse.orchestrator.application.port.out.SupplierRejectedException.Reason;
import com.trippulse.orchestrator.application.port.out.SupplierUnavailableException;
import com.trippulse.orchestrator.domain.ChangePlanner;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Duration;

import static com.trippulse.orchestrator.Fixtures.AVAILABLE;
import static com.trippulse.orchestrator.Fixtures.TOUR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class HttpSupplierGatewayTest {

    final RestClient.Builder builder = RestClient.builder().baseUrl("http://suppliers");
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final HttpSupplierGateway gateway = new HttpSupplierGateway(builder.build());

    static final ChangePlanner.Search SEARCH = new ChangePlanner.Search(TOUR, ItemType.TOUR, "FCO", TOUR.supplierId(),
            TOUR.window().start(), TOUR.window().end(), AVAILABLE, AVAILABLE.plus(Duration.ofHours(24)));

    static String problem(int status, String reason) {
        return "{\"status\":" + status + ",\"detail\":\"no\",\"reason\":\"" + reason + "\"}";
    }

    @Test
    void searchesAlternativesAndMapsOffersToCandidates() {
        server.expect(requestTo("http://suppliers/api/v1/suppliers/tour/alternatives"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.locationCode").value("FCO"))
                .andExpect(jsonPath("$.preferredSupplierId").value(TOUR.supplierId()))
                .andExpect(jsonPath("$.limit").value(5))
                .andRespond(withSuccess("""
                        {"type":"tour","count":1,"offers":[{"offerId":"OFR_1","type":"tour","supplierId":"TOUR-FCO-VATICAN",
                         "name":"Vatican","locationCode":"FCO","start":"2026-12-07T17:00:00Z","end":"2026-12-07T20:00:00Z"}]}""",
                        MediaType.APPLICATION_JSON));

        var candidates = gateway.findAlternatives(SEARCH, 5);

        assertThat(candidates).singleElement().satisfies(c -> {
            assertThat(c.offerId()).isEqualTo("OFR_1");
            assertThat(c.window().start()).isEqualTo(AVAILABLE);
        });
        server.verify();
    }

    @Test
    void holdsSendTheIdempotencyKey() {
        server.expect(requestTo("http://suppliers/api/v1/suppliers/hotel/holds"))
                .andExpect(header("Idempotency-Key", "saga:H1:OFR_1"))
                .andExpect(content().json("{\"offerId\":\"OFR_1\",\"bookingId\":\"BK-1\"}"))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"holdId\":\"HLD-1\",\"status\":\"HELD\"}"));

        assertThat(gateway.placeHold(ItemType.HOTEL, "OFR_1", "BK-1", "saga:H1:OFR_1")).isEqualTo("HLD-1");
    }

    @Test
    void confirmReturnsTheNewReference() {
        server.expect(requestTo("http://suppliers/api/v1/suppliers/coach/holds/HLD-1/confirm"))
                .andRespond(withSuccess("{\"holdId\":\"HLD-1\",\"status\":\"CONFIRMED\",\"confirmationReference\":\"CNF-C-1\"}",
                        MediaType.APPLICATION_JSON));

        assertThat(gateway.confirm(ItemType.COACH, "HLD-1")).isEqualTo("CNF-C-1");
    }

    @Test
    void referencesArePathEncoded() {
        server.expect(requestTo("http://suppliers/api/v1/suppliers/guide/reservations/REF%201/cancellation"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess());

        gateway.cancelReservation(ItemType.GUIDE, "REF 1");
        server.verify();
    }

    @Test
    void conflictsAndNotFoundAreBusinessRejections() {
        server.expect(requestTo("http://suppliers/api/v1/suppliers/tour/holds"))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem(409, "OFFER_UNAVAILABLE")));
        server.expect(requestTo("http://suppliers/api/v1/suppliers/tour/holds/HLD-1/confirm"))
                .andRespond(withStatus(HttpStatus.CONFLICT).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem(409, "HOLD_NOT_ACTIVE")));
        server.expect(requestTo("http://suppliers/api/v1/suppliers/tour/holds/HLD-2"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertReason(() -> gateway.placeHold(ItemType.TOUR, "OFR", "BK-1", "k"), Reason.OFFER_UNAVAILABLE);
        assertReason(() -> gateway.confirm(ItemType.TOUR, "HLD-1"), Reason.HOLD_NOT_ACTIVE);
        assertReason(() -> gateway.release(ItemType.TOUR, "HLD-2"), Reason.UNKNOWN_HOLD);
    }

    @Test
    void unavailableHonoursRetryAfter() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, "10");
        server.expect(requestTo("http://suppliers/api/v1/suppliers/tour/holds/HLD-1"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).headers(headers)
                        .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(problem(503, "CIRCUIT_OPEN")));

        assertThatThrownBy(() -> gateway.release(ItemType.TOUR, "HLD-1"))
                .isInstanceOfSatisfying(SupplierUnavailableException.class, e -> {
                    assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(10));
                    assertThat(e.getMessage()).contains("CIRCUIT_OPEN");
                });
    }

    @Test
    void flightsNeverGoToSupplierAdapters() {
        assertThatThrownBy(() -> gateway.confirm(ItemType.FLIGHT, "x")).isInstanceOf(IllegalArgumentException.class);
    }

    private static void assertReason(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, Reason reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SupplierRejectedException.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }
}
