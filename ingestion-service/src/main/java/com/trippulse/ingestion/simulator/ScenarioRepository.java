package com.trippulse.ingestion.simulator;

import java.util.List;
import java.util.Optional;

/** Where scenario definitions come from (YAML on the classpath today). */
public interface ScenarioRepository {

    List<ScenarioDefinition> findAll();

    default Optional<ScenarioDefinition> find(String name) {
        return findAll().stream().filter(s -> s.name().equals(name)).findFirst();
    }
}
