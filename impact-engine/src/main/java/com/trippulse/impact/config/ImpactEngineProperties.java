package com.trippulse.impact.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param partitions       partition count of disruptions.raw, bookings.itinerary and the index
 *                         repartition topic. They must be equal for the join to be correct.
 * @param verifyPartitions check at startup that the input topics really have {@code partitions}
 * @param purgeInterval    how often expired alert episodes are removed from state
 */
@ConfigurationProperties("trippulse.impact")
public record ImpactEngineProperties(
        @DefaultValue("12") int partitions,
        @DefaultValue("true") boolean verifyPartitions,
        @DefaultValue Dedup dedup,
        @DefaultValue("PT90M") Duration connectionBuffer,
        @DefaultValue("PT24H") Duration cancellationSlip,
        @DefaultValue("PT5M") Duration purgeInterval) {

    /**
     * @param quietPeriod               an alert episode closes after this long without alerts
     * @param escalationDelayStep       delay growth that triggers a reassessment
     * @param escalationWindowExtension window-end extension that triggers a reassessment
     */
    public record Dedup(
            @DefaultValue("PT30M") Duration quietPeriod,
            @DefaultValue("PT30M") Duration escalationDelayStep,
            @DefaultValue("PT30M") Duration escalationWindowExtension) {
    }
}
