package com.trippulse.dashboard.adapter.in.kafka;

import com.trippulse.contracts.Topics;
import com.trippulse.dashboard.application.OpsProjection;
import com.trippulse.dashboard.domain.OpsEvent;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.ConsumerSeekAware;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reads every topic the dashboard shows and folds it into the projection.
 *
 * <p>A read model, not a worker: each instance uses its own consumer group, so every instance sees
 * every event, and it never commits offsets. On each partition assignment (start-up, rebalance) it
 * seeks back by the replay window and rebuilds what it shows from Kafka. Nothing is stored, so
 * there is nothing to migrate or to drift out of step.
 *
 * <p>Nothing here is retried or dead-lettered: an event the dashboard cannot map is logged and
 * skipped, because the pipeline that owns the data has already handled it, and a stuck dashboard
 * would help no one.
 */
public final class OpsEventListener implements ConsumerSeekAware {

    private static final Logger log = LoggerFactory.getLogger(OpsEventListener.class);

    /** One group per process; see the class comment. */
    public static final String GROUP = "ops-dashboard-" + UUID.randomUUID();

    private final OpsProjection projection;
    private final Duration replayWindow;
    private final Clock clock;

    public OpsEventListener(OpsProjection projection, Duration replayWindow, Clock clock) {
        this.projection = projection;
        this.replayWindow = replayWindow;
        this.clock = clock;
    }

    @KafkaListener(id = "ops-dashboard", groupId = "#{T(com.trippulse.dashboard.adapter.in.kafka.OpsEventListener).GROUP}",
            topics = {Topics.DISRUPTIONS_RAW, Topics.BOOKINGS_IMPACTED, Topics.SAGA_PROGRESS,
                    Topics.REBOOKING_OUTCOMES, Topics.COMMS_GENERATED},
            containerFactory = "opsListenerFactory")
    public void onBatch(List<ConsumerRecord<String, Object>> records) {
        List<OpsEvent> events = new ArrayList<>(records.size());
        for (ConsumerRecord<String, Object> record : records) {
            try {
                AvroOpsMapping.toEvent(record.value()).ifPresentOrElse(events::add, () -> log.debug(
                        "Skipping {}-{}@{}: nothing to show", record.topic(), record.partition(), record.offset()));
            } catch (RuntimeException e) {
                log.warn("Skipping {}-{}@{}: {}", record.topic(), record.partition(), record.offset(), e.toString());
            }
        }
        if (!events.isEmpty()) {
            projection.apply(events);
        }
    }

    @Override
    public void onPartitionsAssigned(Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
        long since = clock.instant().minus(replayWindow).toEpochMilli();
        callback.seekToTimestamp(assignments.keySet(), since);
        log.info("Replaying {} partitions from {} ago", assignments.size(), replayWindow);
    }
}
