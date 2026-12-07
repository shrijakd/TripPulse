package com.trippulse.ingestion.adapter.out.scenario;

import com.trippulse.ingestion.simulator.ScenarioDefinition;
import com.trippulse.ingestion.simulator.ScenarioPlanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class YamlScenarioRepositoryTest {

    @Test
    void loadsAllShippedScenariosSortedByName() {
        var repo = new YamlScenarioRepository(YamlScenarioRepository.DEFAULT_LOCATION);

        assertThat(repo.findAll()).extracting(ScenarioDefinition::name)
                .containsExactly("flight-delay-cascade", "storm-closes-airport", "supplier-closure");
        assertThat(repo.find("storm-closes-airport")).get()
                .satisfies(s -> assertThat(s.emissionCount()).isEqualTo(10));
    }

    @Test
    void everyShippedScenarioProducesAValidPlan() {
        var repo = new YamlScenarioRepository(YamlScenarioRepository.DEFAULT_LOCATION);
        Instant now = Instant.parse("2026-12-07T08:00:00Z");

        assertThat(repo.findAll()).allSatisfy(s ->
                assertThat(new ScenarioPlanner().plan(s, "r", now, now, 60)).hasSize(s.emissionCount()));
    }

    @Test
    void typoInAFieldNameFailsLoudly(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("bad.yml"), """
                name: bad
                steps:
                  - at: PT0S
                    wether: { location: FCO, severity: SEVERE, lasts: PT1H }
                """);

        assertThatIllegalStateException()
                .isThrownBy(() -> new YamlScenarioRepository(dir.toUri() + "*.yml"))
                .withMessageContaining("bad.yml");
    }

    @Test
    void durationsAreIso8601(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("ok.yml"), """
                name: ok
                steps:
                  - at: PT90S
                    supplier: { supplierId: COACH-BCN, supplierType: COACH }
                """);

        var scenario = new YamlScenarioRepository(dir.toUri() + "*.yml").find("ok").orElseThrow();

        assertThat(scenario.steps().getFirst().at()).isEqualTo(Duration.ofSeconds(90));
    }
}
