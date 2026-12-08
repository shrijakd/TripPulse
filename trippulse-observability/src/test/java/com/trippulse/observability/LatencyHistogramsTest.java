package com.trippulse.observability;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.NavigableSet;

import static org.assertj.core.api.Assertions.assertThat;

class LatencyHistogramsTest {

    private final LatencyHistograms filter = new LatencyHistograms();

    private static Meter.Id timer(String name) {
        return new Meter.Id(name, Tags.of("uri", "/x"), null, null, Meter.Type.TIMER);
    }

    @Test
    void httpAndKafkaTimersPublishBucketsBetweenFiveMillisecondsAndThirtySeconds() {
        for (String name : LatencyHistograms.TIMERS) {
            DistributionStatisticConfig config = filter.configure(timer(name), DistributionStatisticConfig.DEFAULT)
                    .merge(DistributionStatisticConfig.DEFAULT);

            assertThat(config.isPercentileHistogram()).as(name).isTrue();
            NavigableSet<Double> buckets = config.getHistogramBuckets(true);
            assertThat(buckets.first()).as(name).isGreaterThanOrEqualTo((double) Duration.ofMillis(5).toNanos());
            assertThat(buckets.last()).as(name).isGreaterThanOrEqualTo((double) Duration.ofSeconds(30).toNanos())
                    .isLessThan((double) Duration.ofSeconds(40).toNanos());
            assertThat(buckets).as(name).hasSizeBetween(40, 80);
        }
    }

    @Test
    void aServiceObjectiveSetByTheMeterIsKept() {
        DistributionStatisticConfig own = DistributionStatisticConfig.builder()
                .serviceLevelObjectives((double) Duration.ofSeconds(2).toNanos()).build();

        DistributionStatisticConfig config = filter.configure(timer("http.server.requests"), own);

        assertThat(config.getServiceLevelObjectiveBoundaries()).containsExactly((double) Duration.ofSeconds(2).toNanos());
        assertThat(config.isPercentileHistogram()).isTrue();
    }

    @Test
    void otherTimersAreLeftAsTheyAre() {
        DistributionStatisticConfig config = filter.configure(timer("trippulse.saga.step"), DistributionStatisticConfig.NONE);

        assertThat(config).isSameAs(DistributionStatisticConfig.NONE);
    }
}
