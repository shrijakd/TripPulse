package com.trippulse.impact.adapter.web;

import com.trippulse.impact.application.port.in.ImpactStateQuery;
import com.trippulse.impact.domain.AlertEpisode;
import com.trippulse.impact.domain.DeduplicationPolicy;
import org.apache.kafka.streams.errors.InvalidStateStoreException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static com.trippulse.impact.TestData.T0;
import static com.trippulse.impact.TestData.at;
import static com.trippulse.impact.TestData.closure;
import static com.trippulse.impact.TestData.domain;
import static com.trippulse.impact.TestData.hours;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ImpactStateController.class)
@org.springframework.context.annotation.Import({com.trippulse.impact.config.SecurityConfig.class, com.trippulse.security.test.TestJwts.MockMvcAsAgent.class})
class ImpactStateControllerTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ImpactStateQuery query;

    @Test
    void listsLiveEpisodes() throws Exception {
        AlertEpisode episode = new DeduplicationPolicy(Duration.ofMinutes(30), Duration.ofMinutes(30), Duration.ofMinutes(30))
                .decide(Optional.empty(), domain(closure("c1", at(hours(1)), at(hours(7)), T0)), T0).episode();
        when(query.episodes()).thenReturn(List.of(episode));

        mvc.perform(get("/api/v1/impact/episodes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].episodeId").value("c1"))
                .andExpect(jsonPath("$[0].impactKey").value("LOC:FCO"))
                .andExpect(jsonPath("$[0].type").value("AIRPORT_CLOSURE"))
                .andExpect(jsonPath("$[0].revision").value(0))
                .andExpect(jsonPath("$[0].alertCount").value(1))
                .andExpect(jsonPath("$[0].windowEnd").value("2026-12-07T17:00:00Z"));
    }

    @Test
    void countsBookingsUnderACanonicalisedImpactKey() throws Exception {
        when(query.bookingsUnder("FLT:BA0548:2026-12-07", 5))
                .thenReturn(new ImpactStateQuery.IndexedBookings("FLT:BA0548:2026-12-07", 42, List.of("BK-00001")));

        mvc.perform(get("/api/v1/impact/index/FLT:BA548:2026-12-07").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(42))
                .andExpect(jsonPath("$.bookingIds[0]").value("BK-00001"));
        verify(query).bookingsUnder("FLT:BA0548:2026-12-07", 5);
    }

    @Test
    void malformedImpactKeyIs400() throws Exception {
        mvc.perform(get("/api/v1/impact/index/XYZ:1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("unknown impact key prefix: XYZ:1"));
    }

    @Test
    void stateNotQueryableYetIs503WithRetryAfter() throws Exception {
        when(query.bookingsUnder(anyString(), anyInt())).thenThrow(new InvalidStateStoreException("rebalancing"));

        mvc.perform(get("/api/v1/impact/index/LOC:FCO"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "5"));
    }

    @org.junit.jupiter.api.Test
    void needsAnAgentToken() throws Exception {
        mvc.perform(get("/api/v1/impact/episodes").header(org.springframework.http.HttpHeaders.AUTHORIZATION, ""))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/impact/episodes").header(org.springframework.http.HttpHeaders.AUTHORIZATION,
                        com.trippulse.security.test.TestJwts.noRoles()))
                .andExpect(status().isForbidden());
    }
}
