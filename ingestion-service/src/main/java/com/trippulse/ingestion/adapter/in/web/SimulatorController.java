package com.trippulse.ingestion.adapter.in.web;

import com.trippulse.ingestion.simulator.BookingSeeder;
import com.trippulse.ingestion.simulator.ScenarioRepository;
import com.trippulse.ingestion.simulator.ScenarioRun;
import com.trippulse.ingestion.simulator.ScenarioRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;

/** Demo controls. Only present when {@code trippulse.simulator.enabled=true}; off in production. */
@RestController
@RequestMapping("/api/v1/simulator")
@ConditionalOnProperty(name = "trippulse.simulator.enabled", havingValue = "true", matchIfMissing = true)
class SimulatorController {

    record ScenarioSummary(String name, String description, int emissions) {
    }

    private final ScenarioRepository scenarios;
    private final ScenarioRunner runner;
    private final BookingSeeder seeder;
    private final double defaultSpeed;

    SimulatorController(ScenarioRepository scenarios, ScenarioRunner runner, BookingSeeder seeder,
                        @Value("${trippulse.simulator.default-speed:60}") double defaultSpeed) {
        this.scenarios = scenarios;
        this.runner = runner;
        this.seeder = seeder;
        this.defaultSpeed = defaultSpeed;
    }

    @GetMapping("/scenarios")
    List<ScenarioSummary> scenarios() {
        return scenarios.findAll().stream()
                .map(s -> new ScenarioSummary(s.name(), s.description(), s.emissionCount()))
                .toList();
    }

    @PostMapping("/scenarios/{name}/runs")
    ResponseEntity<ScenarioRun.View> run(@PathVariable String name, @RequestParam(required = false) Double speed) {
        ScenarioRun.View view = runner.start(name, speed == null ? defaultSpeed : speed);
        return ResponseEntity.accepted().location(URI.create("/api/v1/simulator/runs/" + view.runId())).body(view);
    }

    @GetMapping("/runs/{runId}")
    ResponseEntity<ScenarioRun.View> runStatus(@PathVariable String runId) {
        return ResponseEntity.of(runner.run(runId));
    }

    @PostMapping("/bookings")
    ResponseEntity<BookingSeeder.SeedResult> seed(@RequestParam(defaultValue = "200") int count,
                                                  @RequestParam(defaultValue = "42") long seed) {
        return ResponseEntity.status(HttpStatus.CREATED).body(seeder.seed(count, seed));
    }
}
