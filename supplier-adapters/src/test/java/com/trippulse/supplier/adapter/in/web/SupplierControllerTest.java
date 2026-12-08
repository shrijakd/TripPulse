package com.trippulse.supplier.adapter.in.web;

import com.trippulse.supplier.application.port.in.ChaosOperations;
import com.trippulse.supplier.application.port.in.ChaosSettings;
import com.trippulse.supplier.application.port.in.SupplierOperations;
import com.trippulse.supplier.domain.AlternativesQuery;
import com.trippulse.supplier.domain.Hold;
import com.trippulse.supplier.domain.HoldPlacement;
import com.trippulse.supplier.domain.HoldStatus;
import com.trippulse.supplier.domain.Offer;
import com.trippulse.supplier.domain.SupplierRejectedException;
import com.trippulse.supplier.domain.SupplierRejectedException.Kind;
import com.trippulse.supplier.domain.SupplierType;
import com.trippulse.supplier.domain.SupplierUnavailableException;
import com.trippulse.supplier.domain.SupplierUnavailableException.Reason;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {SupplierController.class, ChaosController.class})
@org.springframework.context.annotation.Import({com.trippulse.supplier.config.SecurityConfig.class, com.trippulse.security.test.TestJwts.MockMvcAsAdmin.class})
class SupplierControllerTest {

    static final Instant START = Instant.parse("2026-12-07T15:00:00Z");
    static final Offer OFFER = Offer.of(SupplierType.TOUR, "TOUR-FCO-VATICAN", "Vatican", "FCO", START, START.plusSeconds(10800));
    static final Hold HOLD = new Hold("HLD-1", OFFER, "BK-1", "k1", HoldStatus.HELD, START.minusSeconds(3600),
            START.minusSeconds(2700), null, null);

    @Autowired
    MockMvc mvc;

    @MockitoBean
    SupplierOperations suppliers;

    @MockitoBean
    ChaosOperations chaos;

    @Test
    void searchesAlternatives() throws Exception {
        when(suppliers.alternatives(any())).thenReturn(List.of(OFFER));

        mvc.perform(post("/api/v1/suppliers/tour/alternatives").contentType(MediaType.APPLICATION_JSON).content("""
                        {"locationCode":"FCO","preferredSupplierId":"TOUR-FCO-VATICAN",
                         "desiredStart":"2026-12-07T14:00:00Z","desiredEnd":"2026-12-07T17:00:00Z",
                         "earliestStart":"2026-12-07T15:00:00Z"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("tour"))
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.offers[0].offerId").value(OFFER.offerId()))
                .andExpect(jsonPath("$.offers[0].type").value("tour"));

        ArgumentCaptor<AlternativesQuery> q = ArgumentCaptor.forClass(AlternativesQuery.class);
        verify(suppliers).alternatives(q.capture());
        assertThat(q.getValue().type()).isEqualTo(SupplierType.TOUR);
        assertThat(q.getValue().limit()).isEqualTo(10);
    }

    @Test
    void unknownTypeAndInvalidBodyAreBadRequests() throws Exception {
        mvc.perform(post("/api/v1/suppliers/train/alternatives").contentType(MediaType.APPLICATION_JSON).content("""
                        {"locationCode":"FCO","desiredStart":"2026-12-07T14:00:00Z","desiredEnd":"2026-12-07T17:00:00Z"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("INVALID_REQUEST"));
        mvc.perform(post("/api/v1/suppliers/tour/alternatives").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void newHoldIsCreatedAndAReplayIsOk() throws Exception {
        when(suppliers.placeHold(SupplierType.TOUR, OFFER.offerId(), "BK-1", "k1"))
                .thenReturn(new HoldPlacement(HOLD, false), new HoldPlacement(HOLD, true));
        String body = "{\"offerId\":\"" + OFFER.offerId() + "\",\"bookingId\":\"BK-1\"}";

        mvc.perform(post("/api/v1/suppliers/tour/holds").header("Idempotency-Key", "k1")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/suppliers/tour/holds/HLD-1"))
                .andExpect(jsonPath("$.status").value("HELD"));
        mvc.perform(post("/api/v1/suppliers/tour/holds").header("Idempotency-Key", "k1")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"));
    }

    @Test
    void holdWithoutIdempotencyKeyIsRejected() throws Exception {
        mvc.perform(post("/api/v1/suppliers/tour/holds").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"offerId\":\"x\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void businessRejectionsMapTo409404And422() throws Exception {
        when(suppliers.placeHold(any(), anyString(), any(), eq("gone")))
                .thenThrow(new SupplierRejectedException(Kind.OFFER_UNAVAILABLE, "sold out"));
        when(suppliers.placeHold(any(), anyString(), any(), eq("reused")))
                .thenThrow(new SupplierRejectedException(Kind.IDEMPOTENCY_CONFLICT, "reused"));
        when(suppliers.confirm(SupplierType.TOUR, "HLD-old")).thenThrow(new SupplierRejectedException(Kind.HOLD_NOT_ACTIVE, "expired"));
        when(suppliers.release(SupplierType.TOUR, "HLD-x")).thenThrow(new SupplierRejectedException(Kind.UNKNOWN_HOLD, "no hold"));

        mvc.perform(post("/api/v1/suppliers/tour/holds").header("Idempotency-Key", "gone")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"offerId\":\"x\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("OFFER_UNAVAILABLE"));
        mvc.perform(post("/api/v1/suppliers/tour/holds").header("Idempotency-Key", "reused")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"offerId\":\"x\"}"))
                .andExpect(status().isUnprocessableEntity());
        mvc.perform(post("/api/v1/suppliers/tour/holds/HLD-old/confirm"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("HOLD_NOT_ACTIVE"));
        mvc.perform(delete("/api/v1/suppliers/tour/holds/HLD-x")).andExpect(status().isNotFound());
    }

    @Test
    void unavailableSupplierIs503WithRetryAfter() throws Exception {
        when(suppliers.hold(SupplierType.TOUR, "HLD-1"))
                .thenThrow(new SupplierUnavailableException(SupplierType.TOUR, Reason.CIRCUIT_OPEN, "open", Duration.ofMillis(9500)));

        mvc.perform(get("/api/v1/suppliers/tour/holds/HLD-1"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "10"))
                .andExpect(jsonPath("$.reason").value("CIRCUIT_OPEN"))
                .andExpect(jsonPath("$.supplierType").value("tour"));
    }

    @Test
    void confirmsReleasesAndCancels() throws Exception {
        when(suppliers.confirm(SupplierType.TOUR, "HLD-1")).thenReturn(HOLD.confirmed("CNF-T-1", START));
        when(suppliers.release(SupplierType.TOUR, "HLD-1")).thenReturn(HOLD.withStatus(HoldStatus.RELEASED, START));
        when(suppliers.cancelReservation(SupplierType.HOTEL, "TP-REF-1"))
                .thenReturn(new com.trippulse.supplier.domain.Cancellation(SupplierType.HOTEL, "TP-REF-1", START));

        mvc.perform(post("/api/v1/suppliers/tour/holds/HLD-1/confirm"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.confirmationReference").value("CNF-T-1"));
        mvc.perform(delete("/api/v1/suppliers/tour/holds/HLD-1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RELEASED"));
        mvc.perform(post("/api/v1/suppliers/hotel/reservations/TP-REF-1/cancellation"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void chaosCanBeReadSetAndReset() throws Exception {
        when(chaos.current()).thenReturn(Map.of(SupplierType.TOUR, ChaosSettings.NONE));
        when(chaos.set(eq(SupplierType.TOUR), any())).thenAnswer(inv -> inv.getArgument(1));

        mvc.perform(get("/api/v1/chaos")).andExpect(status().isOk()).andExpect(jsonPath("$.tour.outage").value(false));
        mvc.perform(put("/api/v1/chaos/tour").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"outage\":true,\"failureRate\":0.25,\"latencyMs\":300,\"operations\":[\"hold\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.operations[0]").value("hold"))
                .andExpect(jsonPath("$.outage").value(true))
                .andExpect(jsonPath("$.failureRate").value(0.25))
                .andExpect(jsonPath("$.latencyMs").value(300));
        mvc.perform(put("/api/v1/chaos/tour").contentType(MediaType.APPLICATION_JSON).content("{\"failureRate\":2}"))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/v1/chaos")).andExpect(status().isNoContent());
        verify(chaos).reset();
    }

    @org.junit.jupiter.api.Test
    void theSupplierApiIsOpenButChaosNeedsAnAdmin() throws Exception {
        String none = "";
        String agent = com.trippulse.security.test.TestJwts.agent();
        // Reaches the controller without a token (and fails validation there, not security).
        mvc.perform(post("/api/v1/suppliers/tour/alternatives").header(org.springframework.http.HttpHeaders.AUTHORIZATION, none)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/chaos").header(org.springframework.http.HttpHeaders.AUTHORIZATION, none))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/chaos").header(org.springframework.http.HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isOk());
        mvc.perform(put("/api/v1/chaos/tour").header(org.springframework.http.HttpHeaders.AUTHORIZATION, agent)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"outage\":true}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/chaos").header(org.springframework.http.HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isForbidden());
    }
}
