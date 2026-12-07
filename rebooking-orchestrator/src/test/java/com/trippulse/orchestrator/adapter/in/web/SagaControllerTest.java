package com.trippulse.orchestrator.adapter.in.web;

import com.trippulse.orchestrator.application.port.in.SagaAdministration;
import com.trippulse.orchestrator.application.port.out.ConcurrentSagaUpdateException;
import com.trippulse.orchestrator.domain.CurrentItem;
import com.trippulse.orchestrator.domain.IllegalSagaTransitionException;
import com.trippulse.orchestrator.domain.PlannedChange;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.trippulse.orchestrator.Fixtures.T0;
import static com.trippulse.orchestrator.Fixtures.TOUR;
import static com.trippulse.orchestrator.Fixtures.knockOn;
import static com.trippulse.orchestrator.Fixtures.request;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(SagaController.class)
class SagaControllerTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    SagaAdministration sagas;

    static Saga awaiting() {
        Saga saga = Saga.start(request("imp-1", knockOn(TOUR)), T0);
        saga.beginAttempt(T0);
        saga.planned(List.of(PlannedChange.cancelled(TOUR, "no alternative")), 3, T0);
        return saga;
    }

    @Test
    void listsAndFiltersSagas() throws Exception {
        when(sagas.list(SagaStatus.AWAITING_APPROVAL, "BK-1", 10)).thenReturn(List.of(awaiting()));

        mvc.perform(get("/api/v1/sagas").param("status", "awaiting_approval").param("bookingId", "BK-1").param("limit", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("AWAITING_APPROVAL"))
                .andExpect(jsonPath("$[0].customer").value("Ada Lovelace"));
    }

    @Test
    void showsTheDetailWithItsPlan() throws Exception {
        Saga saga = awaiting();
        when(sagas.find(saga.id())).thenReturn(Optional.of(saga));

        mvc.perform(get("/api/v1/sagas/" + saga.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.saga.sagaId").value(saga.id().toString()))
                .andExpect(jsonPath("$.plan[0].action").value("CANCELLED"))
                .andExpect(jsonPath("$.plan[0].original.supplierReference").value("TOUR-REF-1"));
    }

    @Test
    void unknownSagaIs404AndBadInputIs400() throws Exception {
        UUID id = UUID.randomUUID();
        when(sagas.find(id)).thenReturn(Optional.empty());

        mvc.perform(get("/api/v1/sagas/" + id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/sagas/not-a-uuid")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/sagas").param("status", "nope")).andExpect(status().isBadRequest());
    }

    @Test
    void approvesAndRejects() throws Exception {
        Saga saga = awaiting();
        when(sagas.approve(eq(saga.id()), eq("agent-7"), any())).thenReturn(saga);
        when(sagas.reject(eq(saga.id()), eq("agent-7"), any())).thenReturn(saga);

        mvc.perform(post("/api/v1/sagas/" + saga.id() + "/approve").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decidedBy\":\"agent-7\",\"note\":\"ok\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/sagas/" + saga.id() + "/reject").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decidedBy\":\"agent-7\",\"reason\":\"refund\"}"))
                .andExpect(status().isOk());
        verify(sagas).reject(saga.id(), "agent-7", "refund");
    }

    @Test
    void decisionsOnTheWrongStateOrConcurrentDecisionsConflict() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        when(sagas.approve(eq(a), any(), any())).thenThrow(new IllegalSagaTransitionException("running"));
        when(sagas.approve(eq(b), any(), any())).thenThrow(new ConcurrentSagaUpdateException(b, 3));

        for (UUID id : List.of(a, b)) {
            mvc.perform(post("/api/v1/sagas/" + id + "/approve").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"decidedBy\":\"agent-7\"}"))
                    .andExpect(status().isConflict());
        }
        mvc.perform(post("/api/v1/sagas/" + a + "/approve").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void showsCurrentItems() throws Exception {
        when(sagas.currentItems("BK-1")).thenReturn(List.of(new CurrentItem(TOUR, false, "s-1")));

        mvc.perform(get("/api/v1/bookings/BK-1/items"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].item.itemId").value("T1"))
                .andExpect(jsonPath("$[0].lastSagaId").value("s-1"));
        verify(sagas).currentItems("BK-1");
    }
}
