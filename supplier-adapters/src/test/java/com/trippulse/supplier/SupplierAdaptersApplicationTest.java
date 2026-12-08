package com.trippulse.supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The whole service over HTTP with the real Resilience4j configuration from application.yml:
 * search, hold, confirm, then a chaos outage that opens the tour breaker while hotels stay fine.
 */
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.context.annotation.Import(com.trippulse.security.test.TestJwts.Decoder.class)
class SupplierAdaptersApplicationTest {

    @Autowired
    TestRestTemplate http;

    /** The API needs a token: these tests call it as an admin. */
    @org.junit.jupiter.api.BeforeEach
    void authenticate() {
        com.trippulse.security.test.TestJwts.actAs(http, com.trippulse.security.test.TestJwts.admin());
    }

    @AfterEach
    void resetChaos() {
        http.delete("/api/v1/chaos");
    }

    static HttpEntity<String> json(String body, String idempotencyKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (idempotencyKey != null) {
            headers.set("Idempotency-Key", idempotencyKey);
        }
        return new HttpEntity<>(body, headers);
    }

    static final String TOUR_SEARCH = """
            {"locationCode":"FCO","preferredSupplierId":"TOUR-FCO-VATICAN",
             "desiredStart":"2030-06-01T09:00:00Z","desiredEnd":"2030-06-01T12:00:00Z",
             "earliestStart":"2030-06-01T13:00:00Z","limit":3}""";

    @Test
    @SuppressWarnings("unchecked")
    void searchHoldConfirm() {
        ResponseEntity<Map> found = http.postForEntity("/api/v1/suppliers/tour/alternatives", json(TOUR_SEARCH, null), Map.class);
        assertThat(found.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map<String, Object>> offers = (List<Map<String, Object>>) found.getBody().get("offers");
        assertThat(offers).isNotEmpty();
        String offerId = (String) offers.getFirst().get("offerId");

        ResponseEntity<Map> held = http.postForEntity("/api/v1/suppliers/tour/holds",
                json("{\"offerId\":\"" + offerId + "\",\"bookingId\":\"BK-APP\"}", "app-test-1"), Map.class);
        assertThat(held.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String holdId = (String) held.getBody().get("holdId");

        ResponseEntity<Map> confirmed = http.postForEntity("/api/v1/suppliers/tour/holds/" + holdId + "/confirm", null, Map.class);
        assertThat(confirmed.getBody()).containsEntry("status", "CONFIRMED");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tourOutageOpensOnlyTheTourBreaker() {
        http.put("/api/v1/chaos/tour", json("{\"outage\":true}", null));

        ResponseEntity<Map> last = null;
        for (int i = 0; i < 6; i++) {
            last = http.postForEntity("/api/v1/suppliers/tour/alternatives", json(TOUR_SEARCH, null), Map.class);
            assertThat(last.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(last.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNotBlank();
        }
        assertThat(last.getBody()).containsEntry("reason", "CIRCUIT_OPEN");

        ResponseEntity<Map> hotels = http.postForEntity("/api/v1/suppliers/hotel/alternatives", json("""
                {"locationCode":"FCO","desiredStart":"2030-06-01T14:00:00Z","desiredEnd":"2030-06-03T10:00:00Z"}""", null), Map.class);
        assertThat(hotels.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> health = http.getForEntity("/actuator/health", Map.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        Map<String, Object> breakers = (Map<String, Object>) ((Map<String, Object>) health.getBody().get("components")).get("circuitBreakers");
        assertThat(breakers.toString()).contains("tour").contains("OPEN");

        // Reset closes the breaker again.
        http.exchange("/api/v1/chaos", HttpMethod.DELETE, null, Void.class);
        assertThat(http.postForEntity("/api/v1/suppliers/tour/alternatives", json(TOUR_SEARCH, null), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void prometheusExposesBreakerAndCallMetrics() {
        http.postForEntity("/api/v1/suppliers/coach/alternatives", json("""
                {"locationCode":"FCO","desiredStart":"2030-06-01T14:00:00Z","desiredEnd":"2030-06-01T15:00:00Z"}""", null), Map.class);

        String metrics = http.getForObject("/actuator/prometheus", String.class);

        assertThat(metrics).contains("resilience4j_circuitbreaker_state").contains("trippulse_supplier_calls_seconds");
    }
}
