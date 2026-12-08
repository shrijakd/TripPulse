package com.trippulse.dashboard.adapter.in.web;

import com.trippulse.dashboard.application.LiveUpdates.OpsSnapshot;
import com.trippulse.dashboard.application.OpsProjection;
import com.trippulse.dashboard.application.OverrideService;
import com.trippulse.dashboard.application.port.out.DashboardMetrics;
import com.trippulse.dashboard.application.port.out.Downstream;
import com.trippulse.dashboard.application.port.out.Downstream.Reply;
import com.trippulse.dashboard.config.SecurityConfig;
import com.trippulse.security.test.TestJwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The dashboard's API, with a real OverrideService over a mocked downstream. */
@WebMvcTest(OpsController.class)
@Import({SecurityConfig.class, TestJwts.Decoder.class, OpsControllerTest.Beans.class})
class OpsControllerTest {

    static final String SAGA = "0b6f6a43-6f6c-4d51-9a6a-1f2d3c4b5a69";

    @TestConfiguration
    static class Beans {
        @Bean
        OverrideService overrideService(Downstream downstream) {
            return new OverrideService(downstream, DashboardMetrics.NOOP);
        }
    }

    @Autowired
    MockMvc mvc;

    @MockitoBean
    OpsProjection projection;

    @MockitoBean
    Downstream downstream;

    @Test
    void theSnapshotNeedsAnAgent() throws Exception {
        when(projection.snapshot()).thenReturn(new OpsSnapshot(42, Instant.parse("2026-12-07T10:00:00Z"),
                List.of(), List.of(), List.of()));

        mvc.perform(get("/api/v1/ops/snapshot")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/ops/snapshot").header(HttpHeaders.AUTHORIZATION, TestJwts.noRoles()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/ops/snapshot").header(HttpHeaders.AUTHORIZATION, TestJwts.agent()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(42));
    }

    @Test
    void approveGoesToTheOrchestratorWithTheCallersOwnToken() throws Exception {
        String agent = TestJwts.agent();
        when(downstream.sagaAction(eq(SAGA), eq("approve"), anyString(), anyString()))
                .thenReturn(new Reply(200, "{\"sagaId\":\"" + SAGA + "\",\"status\":\"RUNNING\"}"));

        mvc.perform(post("/api/v1/ops/sagas/{id}/approve", SAGA).header(HttpHeaders.AUTHORIZATION, agent)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\" looks fine \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RUNNING"));

        verify(downstream).sagaAction(SAGA, "approve", "{\"note\":\"looks fine\"}", agent);
    }

    @Test
    void aRejectNoteBecomesTheReasonAndAnEmptyBodyIsFine() throws Exception {
        when(downstream.sagaAction(eq(SAGA), anyString(), anyString(), anyString())).thenReturn(new Reply(200, "{}"));

        mvc.perform(post("/api/v1/ops/sagas/{id}/reject", SAGA).header(HttpHeaders.AUTHORIZATION, TestJwts.agent())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"customer cancelled\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/ops/sagas/{id}/retry", SAGA).header(HttpHeaders.AUTHORIZATION, TestJwts.agent()))
                .andExpect(status().isOk());

        verify(downstream).sagaAction(eq(SAGA), eq("reject"), eq("{\"reason\":\"customer cancelled\"}"), anyString());
        verify(downstream).sagaAction(eq(SAGA), eq("retry"), eq("{}"), anyString());
    }

    @Test
    void aRetryAnswersWithTheDashboardsUrlOfTheNewSaga() throws Exception {
        String next = "4ce5df19-15f1-3d1d-924f-0be610aecb6a";
        when(downstream.sagaAction(eq(SAGA), eq("retry"), anyString(), anyString())).thenReturn(new Reply(201,
                "{\"saga\":{\"sagaId\":\"" + next + "\",\"round\":1}}", "/api/v1/sagas/" + next));

        mvc.perform(post("/api/v1/ops/sagas/{id}/retry", SAGA).header(HttpHeaders.AUTHORIZATION, TestJwts.agent()))
                .andExpect(status().isCreated())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string(HttpHeaders.LOCATION, "/api/v1/ops/sagas/" + next))
                .andExpect(jsonPath("$.saga.round").value(1));
    }

    @Test
    void theOrchestratorsRefusalIsPassedBackAsItCame() throws Exception {
        when(downstream.sagaAction(eq(SAGA), eq("retry"), anyString(), anyString())).thenReturn(new Reply(403,
                "{\"title\":\"Forbidden\",\"status\":403,\"detail\":\"Retry needs a reviewer\"}"));

        mvc.perform(post("/api/v1/ops/sagas/{id}/retry", SAGA).header(HttpHeaders.AUTHORIZATION, TestJwts.agent()))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Retry needs a reviewer"));
    }

    @Test
    void badInputNeverReachesTheOrchestrator() throws Exception {
        String agent = TestJwts.agent();
        mvc.perform(post("/api/v1/ops/sagas/{id}/approve", "not-a-uuid").header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/ops/sagas/{id}/delete", SAGA).header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/ops/sagas/{id}/approve", SAGA).header(HttpHeaders.AUTHORIZATION, agent)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"" + "x".repeat(501) + "\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/ops/sagas/{id}/approve", SAGA)).andExpect(status().isUnauthorized());

        verifyNoInteractions(downstream);
    }

    @Test
    void sagaDetailAndMessagesAreRelayed() throws Exception {
        String agent = TestJwts.agent();
        when(downstream.sagaDetail(SAGA, agent)).thenReturn(new Reply(404, "{\"status\":404}"));
        when(downstream.messagesOf("BK-1", agent)).thenReturn(new Reply(200, "[{\"messageId\":\"m1\"}]"));
        when(downstream.message("m1", agent)).thenReturn(Reply.unavailable("communication service", "not reachable"));

        mvc.perform(get("/api/v1/ops/sagas/{id}", SAGA).header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/ops/bookings/{id}/messages", "BK-1").header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].messageId").value("m1"));
        mvc.perform(get("/api/v1/ops/messages/{id}", "m1").header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.detail").value("communication service is unavailable: not reachable"));
        mvc.perform(get("/api/v1/ops/bookings/{id}/messages", "BK 1;drop").header(HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isBadRequest());
        verify(downstream, never()).messagesOf(eq("BK 1;drop"), anyString());
    }
}
