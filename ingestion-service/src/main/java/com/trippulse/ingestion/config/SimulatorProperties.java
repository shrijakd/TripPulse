package com.trippulse.ingestion.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code trippulse.simulator.*}.
 *
 * @param defaultSpeed time compression for scenario runs; 60 plays a 6-hour storm's alerts in about 6 minutes of emissions
 */
@ConfigurationProperties("trippulse.simulator")
public record SimulatorProperties(Boolean enabled, Double defaultSpeed, Integer schedulerThreads, String scenarios) {

    public SimulatorProperties {
        enabled = enabled == null || enabled;
        defaultSpeed = defaultSpeed == null ? 60.0 : defaultSpeed;
        schedulerThreads = schedulerThreads == null ? 2 : schedulerThreads;
        scenarios = scenarios == null ? "classpath*:scenarios/*.yml" : scenarios;
    }
}
