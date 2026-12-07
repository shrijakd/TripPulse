package com.trippulse.ingestion.config;

import com.trippulse.ingestion.adapter.out.scenario.YamlScenarioRepository;
import com.trippulse.ingestion.application.port.in.IngestFeedUseCase;
import com.trippulse.ingestion.application.port.out.BookingPublisher;
import com.trippulse.ingestion.simulator.BookingGenerator;
import com.trippulse.ingestion.simulator.BookingSeeder;
import com.trippulse.ingestion.simulator.DemoWorld;
import com.trippulse.ingestion.simulator.ScenarioPlanner;
import com.trippulse.ingestion.simulator.ScenarioRepository;
import com.trippulse.ingestion.simulator.ScenarioRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "trippulse.simulator.enabled", havingValue = "true", matchIfMissing = true)
public class SimulatorConfig {

    @Bean
    DemoWorld demoWorld() {
        return new DemoWorld();
    }

    @Bean
    ScenarioRepository scenarioRepository(SimulatorProperties properties) {
        return new YamlScenarioRepository(properties.scenarios());
    }

    @Bean(destroyMethod = "shutdownNow")
    ScheduledExecutorService simulatorScheduler(SimulatorProperties properties) {
        return Executors.newScheduledThreadPool(properties.schedulerThreads(),
                Thread.ofPlatform().name("simulator-", 0).daemon().factory());
    }

    @Bean
    ScenarioRunner scenarioRunner(ScenarioRepository scenarios, IngestFeedUseCase ingest, DemoWorld world,
                                  ScheduledExecutorService simulatorScheduler, Clock clock) {
        return new ScenarioRunner(scenarios, new ScenarioPlanner(), ingest, world, simulatorScheduler, clock,
                () -> "run-" + UUID.randomUUID().toString().substring(0, 8));
    }

    @Bean
    BookingSeeder bookingSeeder(BookingPublisher publisher, DemoWorld world, Clock clock) {
        return new BookingSeeder(new BookingGenerator(), publisher, world, clock);
    }
}
