package com.trippulse.ingestion.simulator;

import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.ingestion.application.IngestionResult;
import com.trippulse.ingestion.application.port.in.IngestFeedUseCase;
import com.trippulse.ingestion.simulator.ScenarioPlanner.PlannedEmission;

import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Plays a scenario: plans it, then schedules each feed message onto the real ingestion use case.
 * Messages are tagged with source SIMULATOR so they are traceable, but otherwise take the
 * production path (normalise, de-duplicate, publish).
 */
public final class ScenarioRunner {

    private static final int RUN_HISTORY = 50;

    private final ScenarioRepository scenarios;
    private final ScenarioPlanner planner;
    private final IngestFeedUseCase ingest;
    private final DemoWorld world;
    private final ScheduledExecutorService scheduler;
    private final Clock clock;
    private final Supplier<String> runIds;

    private final Map<String, ScenarioRun> runs = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, ScenarioRun> eldest) {
            return size() > RUN_HISTORY;
        }
    });

    public ScenarioRunner(ScenarioRepository scenarios, ScenarioPlanner planner, IngestFeedUseCase ingest,
                          DemoWorld world, ScheduledExecutorService scheduler, Clock clock, Supplier<String> runIds) {
        this.scenarios = Objects.requireNonNull(scenarios);
        this.planner = Objects.requireNonNull(planner);
        this.ingest = Objects.requireNonNull(ingest);
        this.world = Objects.requireNonNull(world);
        this.scheduler = Objects.requireNonNull(scheduler);
        this.clock = Objects.requireNonNull(clock);
        this.runIds = Objects.requireNonNull(runIds);
    }

    public ScenarioRun.View start(String scenarioName, double speed) {
        ScenarioDefinition scenario = scenarios.find(scenarioName)
                .orElseThrow(() -> new UnknownScenarioException(scenarioName));
        Instant runStart = clock.instant();
        Instant anchor = world.anchor(runStart);
        String runId = runIds.get();

        List<PlannedEmission> plan = planner.plan(scenario, runId, anchor, runStart, speed);
        ScenarioRun run = new ScenarioRun(runId, scenario.name(), speed, anchor, runStart, plan.size());
        runs.put(runId, run);

        for (PlannedEmission emission : plan) {
            scheduler.schedule(() -> emit(run, emission), emission.offset().toMillis(), TimeUnit.MILLISECONDS);
        }
        return run.view();
    }

    public Optional<ScenarioRun.View> run(String runId) {
        return Optional.ofNullable(runs.get(runId)).map(ScenarioRun::view);
    }

    private void emit(ScenarioRun run, PlannedEmission emission) {
        try {
            IngestionResult result = ingest.ingest(emission.message(), DisruptionSource.SIMULATOR);
            run.recordOutcome(result.outcome());
        } catch (RuntimeException e) {
            run.recordFailure(e);
        }
    }
}
