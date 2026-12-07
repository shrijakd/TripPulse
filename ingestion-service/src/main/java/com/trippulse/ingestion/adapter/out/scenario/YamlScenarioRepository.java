package com.trippulse.ingestion.adapter.out.scenario;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.trippulse.ingestion.simulator.ScenarioDefinition;
import com.trippulse.ingestion.simulator.ScenarioRepository;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Loads every scenario once, at startup. A malformed or duplicate scenario stops the service from
 * starting: a demo that fails at boot beats one that fails halfway through, in front of an audience.
 */
public class YamlScenarioRepository implements ScenarioRepository {

    public static final String DEFAULT_LOCATION = "classpath*:scenarios/*.yml";

    private final List<ScenarioDefinition> scenarios;

    public YamlScenarioRepository(String locationPattern) {
        ObjectMapper yaml = new ObjectMapper(new YAMLFactory())
                .findAndRegisterModules()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources(locationPattern);
            List<ScenarioDefinition> loaded = new ArrayList<>();
            Set<String> names = new HashSet<>();
            for (Resource resource : resources) {
                ScenarioDefinition scenario = read(yaml, resource);
                if (!names.add(scenario.name())) {
                    throw new IllegalStateException("duplicate scenario name '" + scenario.name() + "'");
                }
                loaded.add(scenario);
            }
            loaded.sort(Comparator.comparing(ScenarioDefinition::name));
            this.scenarios = List.copyOf(loaded);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot list scenarios at " + locationPattern, e);
        }
    }

    private static ScenarioDefinition read(ObjectMapper yaml, Resource resource) {
        try (InputStream in = resource.getInputStream()) {
            return yaml.readValue(in, ScenarioDefinition.class);
        } catch (IOException e) {
            throw new IllegalStateException("invalid scenario file " + resource.getFilename() + ": " + e.getMessage(), e);
        }
    }

    @Override
    public List<ScenarioDefinition> findAll() {
        return scenarios;
    }
}
