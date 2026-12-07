package com.trippulse.ingestion.simulator;

import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.ingestion.adapter.out.scenario.YamlScenarioRepository;
import com.trippulse.ingestion.application.IngestionResult;
import com.trippulse.ingestion.application.PublishFailedException;
import com.trippulse.ingestion.application.port.in.IngestFeedUseCase;
import com.trippulse.ingestion.domain.feed.FeedMessage;
import com.trippulse.ingestion.domain.feed.WeatherAlert;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

class ScenarioRunnerTest {

    private static final Instant NOW = Instant.parse("2026-12-07T08:20:00Z");

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final List<FeedMessage> ingested = new CopyOnWriteArrayList<>();
    private final List<DisruptionSource> sources = new CopyOnWriteArrayList<>();
    private final DemoWorld world = new DemoWorld();

    @AfterEach
    void stop() {
        scheduler.shutdownNow();
    }

    private ScenarioRunner runner(IngestFeedUseCase ingest) {
        return new ScenarioRunner(new YamlScenarioRepository(YamlScenarioRepository.DEFAULT_LOCATION),
                new ScenarioPlanner(), ingest, world, scheduler, Clock.fixed(NOW, ZoneOffset.UTC), () -> "run-x");
    }

    private IngestionResult record(FeedMessage message, DisruptionSource source) {
        ingested.add(message);
        sources.add(source);
        return new IngestionResult(IngestionResult.Outcome.PUBLISHED, "e", null);
    }

    @Test
    void emitsEveryPlannedMessageAsSimulatorAndCompletes() {
        ScenarioRunner runner = runner(this::record);

        ScenarioRun.View started = runner.start("storm-closes-airport", ScenarioPlanner.MAX_SPEED);

        assertThat(started.planned()).isEqualTo(10);
        await().atMost(5, TimeUnit.SECONDS).until(() -> runner.run("run-x").orElseThrow().status() != ScenarioRun.Status.RUNNING);
        ScenarioRun.View done = runner.run("run-x").orElseThrow();
        assertThat(done.status()).isEqualTo(ScenarioRun.Status.COMPLETED);
        assertThat(done.outcomes()).containsEntry(IngestionResult.Outcome.PUBLISHED, 10);
        assertThat(ingested).hasSize(10).hasAtLeastOneElementOfType(WeatherAlert.class);
        assertThat(sources).containsOnly(DisruptionSource.SIMULATOR);
    }

    @Test
    void usesTheSeededAnchorSoAlertsLineUpWithBookings() {
        Instant seeded = Instant.parse("2026-12-07T07:00:00Z");
        world.reanchor(seeded);

        assertThat(runner(this::record).start("supplier-closure", ScenarioPlanner.MAX_SPEED).anchor()).isEqualTo(seeded);
    }

    @Test
    void publishFailuresAreCountedNotFatal() {
        ScenarioRunner runner = runner((m, s) -> {
            throw new PublishFailedException("down", new RuntimeException());
        });

        runner.start("supplier-closure", ScenarioPlanner.MAX_SPEED);

        await().atMost(5, TimeUnit.SECONDS).until(() -> runner.run("run-x").orElseThrow().status() != ScenarioRun.Status.RUNNING);
        ScenarioRun.View done = runner.run("run-x").orElseThrow();
        assertThat(done.status()).isEqualTo(ScenarioRun.Status.COMPLETED_WITH_ERRORS);
        assertThat(done.failed()).isEqualTo(2);
        assertThat(done.lastError()).contains("PublishFailedException");
    }

    @Test
    void unknownScenarioIsRejected() {
        assertThatThrownBy(() -> runner(this::record).start("volcano", 60)).isInstanceOf(UnknownScenarioException.class);
    }
}
