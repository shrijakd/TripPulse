package com.trippulse.orchestrator.adapter.in.web;

import com.trippulse.orchestrator.application.port.in.SagaAdministration;
import com.trippulse.orchestrator.application.port.in.SagaAdministration.Requester;
import com.trippulse.orchestrator.application.port.in.SagaAdministration.RetryNotPermittedException;
import com.trippulse.orchestrator.application.port.out.ConcurrentSagaUpdateException;
import com.trippulse.orchestrator.config.SecurityConfig;
import com.trippulse.orchestrator.domain.CurrentItem;
import com.trippulse.orchestrator.domain.IllegalSagaTransitionException;
import com.trippulse.orchestrator.domain.PlannedChange;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaStatus;
import com.trippulse.security.test.TestJwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.trippulse.orchestrator.Fixtures.T0;
import static com.trippulse.orchestrator.Fixtures.TOUR;
import static com.trippulse.orchestrator.Fixtures.knockOn;
import static com.trippulse.orchestrator.Fixtures.request;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(SagaController.class)
@Import({SecurityConfig.class, TestJwts.Decoder.class})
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

    static Saga rejected() {
        Saga saga = awaiting();
        saga.reject("agent-1", "customer said no", T0);
        return saga;
    }

    private static MockHttpServletRequestBuilder asAgent(MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION, TestJwts.agent());
    }

    private static MockHttpServletRequestBuilder asAdmin(MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION, TestJwts.admin());
    }

    @Test
    void listsAndFiltersSagas() throws Exception {
        when(sagas.list(SagaStatus.AWAITING_APPROVAL, "BK-1", 10)).thenReturn(List.of(awaiting()));

        mvc.perform(asAgent(get("/api/v1/sagas").param("status", "awaiting_approval").param("bookingId", "BK-1")
                        .param("limit", "10")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("AWAITING_APPROVAL"))
                .andExpect(jsonPath("$[0].customer").value("Ada Lovelace"))
                .andExpect(jsonPath("$[0].round").value(0))
                .andExpect(jsonPath("$[0].retryPolicy").value("NOT_RETRYABLE"));
    }

    @Test
    void showsTheDetailWithItsPlan() throws Exception {
        Saga saga = awaiting();
        when(sagas.find(saga.id())).thenReturn(Optional.of(saga));

        mvc.perform(asAgent(get("/api/v1/sagas/" + saga.id())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.saga.sagaId").value(saga.id().toString()))
                .andExpect(jsonPath("$.plan[0].action").value("CANCELLED"))
                .andExpect(jsonPath("$.plan[0].original.supplierReference").value("TOUR-REF-1"));
    }

    @Test
    void unknownSagaIs404AndBadInputIs400() throws Exception {
        UUID id = UUID.randomUUID();
        when(sagas.find(id)).thenReturn(Optional.empty());

        mvc.perform(asAgent(get("/api/v1/sagas/" + id))).andExpect(status().isNotFound());
        mvc.perform(asAgent(get("/api/v1/sagas/not-a-uuid"))).andExpect(status().isBadRequest());
        mvc.perform(asAgent(get("/api/v1/sagas").param("status", "nope"))).andExpect(status().isBadRequest());
    }

    @Test
    void withoutATokenNothingIsAnswered() throws Exception {
        mvc.perform(get("/api/v1/sagas")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/sagas/" + UUID.randomUUID() + "/approve")).andExpect(status().isUnauthorized());
        verifyNoInteractions(sagas);
    }

    @Test
    void aTokenWithoutTheAgentRoleIsForbidden() throws Exception {
        mvc.perform(get("/api/v1/sagas").header(HttpHeaders.AUTHORIZATION, TestJwts.noRoles()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(sagas);
    }

    /** The decider is whoever holds the token. A decidedBy in the body cannot put words in someone else's mouth. */
    @Test
    void approvesAndRejectsInTheCallersName() throws Exception {
        Saga saga = awaiting();
        when(sagas.approve(eq(saga.id()), eq(TestJwts.AGENT_USER), any())).thenReturn(saga);
        when(sagas.reject(eq(saga.id()), eq(TestJwts.AGENT_USER), any())).thenReturn(saga);

        mvc.perform(asAgent(post("/api/v1/sagas/" + saga.id() + "/approve")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decidedBy\":\"someone-else\",\"note\":\"ok\"}"))
                .andExpect(status().isOk());
        mvc.perform(asAgent(post("/api/v1/sagas/" + saga.id() + "/reject")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"refund\"}"))
                .andExpect(status().isOk());

        verify(sagas).approve(saga.id(), TestJwts.AGENT_USER, "ok");
        verify(sagas).reject(saga.id(), TestJwts.AGENT_USER, "refund");
        verify(sagas, never()).approve(eq(saga.id()), eq("someone-else"), any());
    }

    @Test
    void aBodyIsOptionalButBoundedInSize() throws Exception {
        Saga saga = awaiting();
        when(sagas.approve(eq(saga.id()), any(), any())).thenReturn(saga);

        mvc.perform(asAgent(post("/api/v1/sagas/" + saga.id() + "/approve"))).andExpect(status().isOk());
        verify(sagas).approve(saga.id(), TestJwts.AGENT_USER, null);

        mvc.perform(asAgent(post("/api/v1/sagas/" + saga.id() + "/approve")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"" + "x".repeat(501) + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void decisionsOnTheWrongStateOrConcurrentDecisionsConflict() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        when(sagas.approve(eq(a), any(), any())).thenThrow(new IllegalSagaTransitionException("running"));
        when(sagas.approve(eq(b), any(), any())).thenThrow(new ConcurrentSagaUpdateException(b, 3));

        for (UUID id : List.of(a, b)) {
            mvc.perform(asAgent(post("/api/v1/sagas/" + id + "/approve")).contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isConflict());
        }
    }

    @Test
    void anAgentRetriesAsAnAgentAndGets201WithTheNewSaga() throws Exception {
        Saga previous = rejected();
        Saga next = Saga.retry(previous, TestJwts.AGENT_USER, "customer changed their mind", T0);
        when(sagas.retry(eq(previous.id()), any(), any())).thenReturn(next);

        mvc.perform(asAgent(post("/api/v1/sagas/" + previous.id() + "/retry")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"customer changed their mind\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, "/api/v1/sagas/" + next.id()))
                .andExpect(jsonPath("$.saga.round").value(1))
                .andExpect(jsonPath("$.saga.retryOf").value(previous.id().toString()))
                .andExpect(jsonPath("$.retry.requestedBy").value(TestJwts.AGENT_USER));

        verify(sagas).retry(previous.id(), new Requester(TestJwts.AGENT_USER, false), "customer changed their mind");
    }

    @Test
    void anAdminRetriesAsAReviewer() throws Exception {
        Saga previous = rejected();
        when(sagas.retry(eq(previous.id()), any(), any()))
                .thenReturn(Saga.retry(previous, TestJwts.ADMIN_USER, null, T0));

        mvc.perform(asAdmin(post("/api/v1/sagas/" + previous.id() + "/retry"))).andExpect(status().isCreated());

        verify(sagas).retry(previous.id(), new Requester(TestJwts.ADMIN_USER, true), null);
    }

    @Test
    void retryRefusalsMapTo403And409() throws Exception {
        UUID needsReview = UUID.randomUUID();
        UUID alreadyRetried = UUID.randomUUID();
        when(sagas.retry(eq(needsReview), any(), any())).thenThrow(new RetryNotPermittedException(needsReview));
        when(sagas.retry(eq(alreadyRetried), any(), any()))
                .thenThrow(new IllegalSagaTransitionException("saga was already retried"));

        mvc.perform(asAgent(post("/api/v1/sagas/" + needsReview + "/retry")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.title").value("Retry needs a reviewer"));
        mvc.perform(asAgent(post("/api/v1/sagas/" + alreadyRetried + "/retry"))).andExpect(status().isConflict());
    }

    @Test
    void showsCurrentItems() throws Exception {
        when(sagas.currentItems("BK-1")).thenReturn(List.of(new CurrentItem(TOUR, false, "s-1")));

        mvc.perform(asAgent(get("/api/v1/bookings/BK-1/items")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].item.itemId").value("T1"))
                .andExpect(jsonPath("$[0].lastSagaId").value("s-1"));
        verify(sagas).currentItems("BK-1");
    }
}
