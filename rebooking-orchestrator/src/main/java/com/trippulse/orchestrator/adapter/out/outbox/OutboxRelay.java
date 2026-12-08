package com.trippulse.orchestrator.adapter.out.outbox;

import com.trippulse.observability.TraceHeaders;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.apache.avro.specific.SpecificRecordBase;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Publishes outbox rows to Kafka. Polling (about every 100 ms) rather than change data capture:
 * no extra infrastructure, and the delay is small against the 2 s latency budget.
 *
 * <ul>
 *   <li>{@code FOR UPDATE SKIP LOCKED}: several instances can relay at once without taking the
 *       same rows.</li>
 *   <li>Rows are sent in {@code seq} order and marked published only after Kafka acknowledged every
 *       send (acks=all). A crash in between republishes them: <b>at-least-once</b>. Event ids are
 *       deterministic, so consumers drop the copies, and each progress event carries a per-saga
 *       sequence for ordering.</li>
 *   <li>A Kafka outage rolls the batch back; the rows simply wait. Saga processing never blocks on
 *       Kafka.</li>
 *   <li>Each row carries the trace context of the saga step that wrote it. The relay publishes
 *       inside an {@code outbox publish} span continuing that trace, so a trace runs from the impact
 *       through the saga to the customer message even though another thread, maybe after a
 *       restart, sends the event.</li>
 * </ul>
 */
public final class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    record Row(long seq, String topic, String key, String eventType, byte[] payload, String headers) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final KafkaTemplate<String, SpecificRecordBase> kafka;
    private final TraceHeaders tracing;
    private final Clock clock;
    private final int batchSize;
    private final Duration sendTimeout;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    private final Counter published;
    private final Counter failures;
    private final AtomicLong oldestPendingAgeMs = new AtomicLong();

    public OutboxRelay(JdbcClient jdbc, TransactionTemplate tx, KafkaTemplate<String, SpecificRecordBase> kafka,
                       TraceHeaders tracing, Clock clock, int batchSize, Duration sendTimeout, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.kafka = kafka;
        this.tracing = tracing;
        this.clock = clock;
        this.batchSize = batchSize;
        this.sendTimeout = sendTimeout;
        this.published = Counter.builder("trippulse.outbox.published").description("Outbox events published to Kafka").register(meters);
        this.failures = Counter.builder("trippulse.outbox.publish.failures").description("Failed outbox publish batches").register(meters);
        Gauge.builder("trippulse.outbox.lag.seconds", oldestPendingAgeMs, v -> v.get() / 1000.0)
                .description("Age of the oldest unpublished outbox event").register(meters);
    }

    /** Publishes until the outbox is drained or a batch fails. Returns the number published. */
    public int relay() {
        int total = 0;
        try {
            int sent;
            do {
                sent = publishBatch();
                total += sent;
            } while (sent == batchSize);
        } catch (RuntimeException e) {
            failures.increment();
            log.warn("Outbox publish failed, will retry: {}", e.toString());
        }
        refreshLag();
        return total;
    }

    int publishBatch() {
        Integer sent = tx.execute(status -> {
            List<Row> rows = jdbc.sql("""
                            SELECT seq, topic, booking_id, event_type, payload, headers::text AS headers
                            FROM outbox_event WHERE published_at IS NULL
                            ORDER BY seq LIMIT :limit FOR UPDATE SKIP LOCKED""")
                    .param("limit", batchSize)
                    .query((rs, n) -> new Row(rs.getLong("seq"), rs.getString("topic"), rs.getString("booking_id"),
                            rs.getString("event_type"), rs.getBytes("payload"), rs.getString("headers")))
                    .list();
            if (rows.isEmpty()) {
                return 0;
            }
            CompletableFuture<?>[] sends = rows.stream().map(this::send).toArray(CompletableFuture[]::new);
            try {
                CompletableFuture.allOf(sends).get(sendTimeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while publishing", e);
            } catch (Exception e) {
                throw new IllegalStateException("Kafka did not acknowledge the batch", e);
            }
            jdbc.sql("UPDATE outbox_event SET published_at = :now WHERE seq IN (:seqs)")
                    .param("now", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
                    .param("seqs", rows.stream().map(Row::seq).toList())
                    .update();
            return rows.size();
        });
        int n = sent == null ? 0 : sent;
        published.increment(n);
        return n;
    }

    /**
     * Sends one row. Its stored trace headers are not copied onto the record: they name the parent
     * of an {@code outbox publish} span, and the observed send then writes that span's context.
     * Package-private for tests.
     */
    CompletableFuture<?> send(Row row) {
        ProducerRecord<String, SpecificRecordBase> record = new ProducerRecord<>(row.topic(), row.key(),
                AvroOutboxEncoder.decode(row.eventType(), row.payload()));
        Map<String, String> stored = headers(row.headers());
        stored.forEach((k, v) -> {
            if (!tracing.isTraceField(k)) {
                record.headers().add(new RecordHeader(k, v.getBytes(StandardCharsets.UTF_8)));
            }
        });
        if (stored.keySet().stream().noneMatch(tracing::isTraceField)) {
            return kafka.send(record);
        }
        Span span = tracing.continueTrace("outbox publish", stored::get);
        span.tag("messaging.destination.name", row.topic());
        span.tag("trippulse.event_type", row.eventType());
        try (Tracer.SpanInScope ignored = tracing.inScope(span)) {
            return kafka.send(record).whenComplete((result, error) -> {
                if (error != null) {
                    span.error(error);
                }
                span.end();
            });
        } catch (RuntimeException e) {
            span.error(e);
            span.end();
            throw e;
        }
    }

    private Map<String, String> headers(String json) {
        try {
            return mapper.readValue(json, new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() {
            });
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return Map.of();
        }
    }

    /** Age of the oldest unpublished event, or empty when the outbox is drained. */
    public Optional<Duration> oldestPendingAge() {
        Optional<OffsetDateTime> oldest = jdbc.sql("SELECT min(created_at) FROM outbox_event WHERE published_at IS NULL")
                .query(OffsetDateTime.class)
                .optional();
        return oldest.map(t -> Duration.between(t.toInstant(), clock.instant()));
    }

    private void refreshLag() {
        try {
            oldestPendingAgeMs.set(oldestPendingAge().map(Duration::toMillis).orElse(0L));
        } catch (RuntimeException e) {
            log.debug("Could not read outbox lag: {}", e.toString());
        }
    }

    /** Deletes published events older than the retention: the outbox is a queue, not an archive. */
    public int purgePublishedBefore(Instant cutoff) {
        return jdbc.sql("DELETE FROM outbox_event WHERE published_at IS NOT NULL AND published_at < :cutoff")
                .param("cutoff", OffsetDateTime.ofInstant(cutoff, ZoneOffset.UTC))
                .update();
    }
}
