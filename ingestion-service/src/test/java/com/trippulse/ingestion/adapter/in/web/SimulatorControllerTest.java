package com.trippulse.ingestion.adapter.in.web;

import com.trippulse.ingestion.application.IngestionResult;
import com.trippulse.ingestion.simulator.BookingSeeder;
import com.trippulse.ingestion.simulator.ScenarioDefinition;
import com.trippulse.ingestion.simulator.ScenarioRepository;
import com.trippulse.ingestion.simulator.ScenarioRun;
import com.trippulse.ingestion.simulator.ScenarioRunner;
import com.trippulse.ingestion.simulator.UnknownScenarioException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = SimulatorController.class)
@org.springframework.context.annotation.Import({com.trippulse.ingestion.config.SecurityConfig.class, com.trippulse.security.test.TestJwts.MockMvcAsAdmin.class})
class SimulatorControllerTest {

    private static final Instant T = Instant.parse("2026-12-07T08:00:00Z");

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ScenarioRepository scenarios;
    @MockitoBean
    ScenarioRunner runner;
    @MockitoBean
    BookingSeeder seeder;

    private static ScenarioRun.View view(ScenarioRun.Status status) {
        return new ScenarioRun.View("run-1", "storm-closes-airport", 60, T, T, 10,
                Map.of(IngestionResult.Outcome.PUBLISHED, 10), 0, null, status);
    }

    @Test
    void listsScenarios() throws Exception {
        when(scenarios.findAll()).thenReturn(List.of(new ScenarioDefinition("storm-closes-airport", "Storm",
                List.of(new ScenarioDefinition.Step(null, new ScenarioDefinition.Repeat(4, java.time.Duration.ofMinutes(15)),
                        null, null, new ScenarioDefinition.SupplierStep("X", com.trippulse.domain.booking.ItemType.TOUR, null, null, null))))));

        mvc.perform(get("/api/v1/simulator/scenarios"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("storm-closes-airport"))
                .andExpect(jsonPath("$[0].emissions").value(4));
    }

    @Test
    void startingARunReturns202WithLocationAndUsesDefaultSpeed() throws Exception {
        when(runner.start(eq("storm-closes-airport"), eq(60.0))).thenReturn(view(ScenarioRun.Status.RUNNING));

        mvc.perform(post("/api/v1/simulator/scenarios/storm-closes-airport/runs"))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "/api/v1/simulator/runs/run-1"))
                .andExpect(jsonPath("$.planned").value(10));
    }

    @Test
    void unknownScenarioIs404() throws Exception {
        when(runner.start(eq("volcano"), anyDouble())).thenThrow(new UnknownScenarioException("volcano"));

        mvc.perform(post("/api/v1/simulator/scenarios/volcano/runs?speed=10"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("unknown scenario 'volcano'"));
    }

    @Test
    void runStatusOr404() throws Exception {
        when(runner.run("run-1")).thenReturn(Optional.of(view(ScenarioRun.Status.COMPLETED)));
        when(runner.run("nope")).thenReturn(Optional.empty());

        mvc.perform(get("/api/v1/simulator/runs/run-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        mvc.perform(get("/api/v1/simulator/runs/nope")).andExpect(status().isNotFound());
    }

    @Test
    void seedingBookingsIs201() throws Exception {
        when(seeder.seed(500, 7)).thenReturn(new BookingSeeder.SeedResult(500, 7, T));

        mvc.perform(post("/api/v1/simulator/bookings?count=500&seed=7"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.published").value(500))
                .andExpect(jsonPath("$.anchor").value("2026-12-07T08:00:00Z"));
    }

    @Test
    void badSeedCountIs400() throws Exception {
        when(seeder.seed(0, 42)).thenThrow(new IllegalArgumentException("count must be 1..20000"));

        mvc.perform(post("/api/v1/simulator/bookings?count=0")).andExpect(status().isBadRequest());
    }

    @org.junit.jupiter.api.Test
    void agentsMayLookButOnlyAdminsMayPlayOrSeed() throws Exception {
        String agent = com.trippulse.security.test.TestJwts.agent();
        mvc.perform(get("/api/v1/simulator/scenarios").header(org.springframework.http.HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/simulator/scenarios/storm-closes-airport/runs")
                        .header(org.springframework.http.HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/simulator/bookings?count=5").header(org.springframework.http.HttpHeaders.AUTHORIZATION, agent))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/simulator/bookings?count=5").header(org.springframework.http.HttpHeaders.AUTHORIZATION, ""))
                .andExpect(status().isUnauthorized());
    }
}
