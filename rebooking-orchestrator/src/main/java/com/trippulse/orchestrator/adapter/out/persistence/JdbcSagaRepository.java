package com.trippulse.orchestrator.adapter.out.persistence;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.shared.TimeWindow;
import com.trippulse.orchestrator.application.port.out.ConcurrentSagaUpdateException;
import com.trippulse.orchestrator.application.port.out.SagaRepository;
import com.trippulse.orchestrator.domain.ChangeAction;
import com.trippulse.orchestrator.domain.CurrentItem;
import com.trippulse.orchestrator.domain.ItemSnapshot;
import com.trippulse.orchestrator.domain.OutcomeStatus;
import com.trippulse.orchestrator.domain.PlannedChange;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaEvent;
import com.trippulse.orchestrator.domain.SagaRetry;
import com.trippulse.orchestrator.domain.SagaStatus;
import com.trippulse.orchestrator.domain.SagaStep;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Postgres through {@link JdbcClient}: plain SQL, no ORM. The saga is one row; each save is one
 * transaction holding the saga update, its outbox rows and (for a finished rebooking) the
 * booking's current items.
 */
public final class JdbcSagaRepository implements SagaRepository {

    private static final String TERMINAL = "('COMPLETED','COMPENSATED','FAILED','REJECTED')";
    private static final String COLUMNS = """
            saga_id, impact_id, booking_id, status, step, attempt, request::text AS request, plan::text AS plan,
            failed_step, failure_reason, outcome, decision::text AS decision, progress_sequence, next_attempt_at,
            created_at, updated_at, completed_at, version, round, retry_of, retry_requested_by, retry_note,
            retry_requested_at""";

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final OutboxEncoder encoder;
    private final SagaJson json = new SagaJson();

    public JdbcSagaRepository(JdbcClient jdbc, TransactionTemplate tx, OutboxEncoder encoder) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.encoder = encoder;
    }

    @Override
    public boolean create(Saga saga) {
        Boolean created = tx.execute(status -> {
            int rows = jdbc.sql("""
                            INSERT INTO saga (saga_id, impact_id, booking_id, booking_version, status, step, attempt, request,
                                              plan, progress_sequence, next_attempt_at, created_at, updated_at, version,
                                              round, retry_of, retry_requested_by, retry_note, retry_requested_at)
                            VALUES (:id, :impactId, :bookingId, :bookingVersion, :status, :step, :attempt, :request::jsonb,
                                    :plan::jsonb, :progress, :nextAttemptAt, :createdAt, :updatedAt, 1,
                                    :round, :retryOf, :retryBy, :retryNote, :retryAt)
                            ON CONFLICT DO NOTHING""")
                    .param("id", saga.id())
                    .param("impactId", saga.impactId())
                    .param("bookingId", saga.bookingId())
                    .param("bookingVersion", saga.request().bookingVersion())
                    .param("status", saga.status().name())
                    .param("step", saga.step().name())
                    .param("attempt", saga.attempt())
                    .param("request", json.write(saga.request()))
                    .param("plan", json.write(saga.plan()))
                    .param("progress", saga.progressSequence())
                    .param("nextAttemptAt", ts(saga.nextAttemptAt().orElse(null)))
                    .param("createdAt", ts(saga.createdAt()))
                    .param("updatedAt", ts(saga.updatedAt()))
                    .param("round", saga.round())
                    .param("retryOf", saga.retry().map(SagaRetry::retryOf).orElse(null))
                    .param("retryBy", saga.retry().map(SagaRetry::requestedBy).orElse(null))
                    .param("retryNote", saga.retry().map(SagaRetry::note).orElse(null))
                    .param("retryAt", ts(saga.retry().map(SagaRetry::requestedAt).orElse(null)))
                    .update();
            if (rows == 0) {
                return false;
            }
            writeOutbox(saga);
            return true;
        });
        if (Boolean.TRUE.equals(created)) {
            saga.markPersisted(1);
            return true;
        }
        return false;
    }

    @Override
    public void save(Saga saga) {
        long expected = saga.version();
        tx.executeWithoutResult(status -> {
            int rows = jdbc.sql("""
                            UPDATE saga SET status = :status, step = :step, attempt = :attempt, plan = :plan::jsonb,
                                   failed_step = :failedStep, failure_reason = :failureReason, outcome = :outcome,
                                   decision = :decision::jsonb, progress_sequence = :progress,
                                   next_attempt_at = :nextAttemptAt, updated_at = :updatedAt, completed_at = :completedAt,
                                   version = version + 1
                            WHERE saga_id = :id AND version = :version""")
                    .param("status", saga.status().name())
                    .param("step", saga.step().name())
                    .param("attempt", saga.attempt())
                    .param("plan", json.write(saga.plan()))
                    .param("failedStep", saga.failedStep().map(Enum::name).orElse(null))
                    .param("failureReason", saga.failureReason().orElse(null))
                    .param("outcome", saga.outcome().map(Enum::name).orElse(null))
                    .param("decision", saga.decision().map(json::write).orElse(null))
                    .param("progress", saga.progressSequence())
                    .param("nextAttemptAt", ts(saga.nextAttemptAt().orElse(null)))
                    .param("updatedAt", ts(saga.updatedAt()))
                    .param("completedAt", ts(saga.completedAt().orElse(null)))
                    .param("id", saga.id())
                    .param("version", expected)
                    .update();
            if (rows == 0) {
                throw new ConcurrentSagaUpdateException(saga.id(), expected);
            }
            writeOutbox(saga);
            if (saga.outcome().filter(o -> o == OutcomeStatus.REBOOKED).isPresent()) {
                recordCurrentItems(saga);
            }
        });
        saga.markPersisted(expected + 1);
    }

    @Override
    public Optional<Saga> find(UUID sagaId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM saga WHERE saga_id = :id")
                .param("id", sagaId)
                .query(this::saga)
                .optional();
    }

    @Override
    public Optional<Saga> headOf(String bookingId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM saga WHERE booking_id = :bookingId AND status NOT IN " + TERMINAL
                        + " ORDER BY seq LIMIT 1")
                .param("bookingId", bookingId)
                .query(this::saga)
                .optional();
    }

    @Override
    public List<String> bookingsDue(Instant now, int limit) {
        return jdbc.sql("""
                        SELECT booking_id FROM (
                            SELECT DISTINCT ON (booking_id) booking_id, status, next_attempt_at
                            FROM saga WHERE status NOT IN %s
                            ORDER BY booking_id, seq) head
                        WHERE status IN ('STARTED', 'RUNNING', 'COMPENSATING')
                          AND (next_attempt_at IS NULL OR next_attempt_at <= :now)
                        ORDER BY next_attempt_at NULLS FIRST
                        LIMIT :limit""".formatted(TERMINAL))
                .param("now", ts(now))
                .param("limit", limit)
                .query(String.class)
                .list();
    }

    @Override
    public List<Saga> list(SagaStatus status, String bookingId, int limit) {
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM saga WHERE TRUE");
        Map<String, Object> params = new LinkedHashMap<>();
        if (status != null) {
            sql.append(" AND status = :status");
            params.put("status", status.name());
        }
        if (bookingId != null && !bookingId.isBlank()) {
            sql.append(" AND booking_id = :bookingId");
            params.put("bookingId", bookingId);
        }
        sql.append(" ORDER BY seq DESC LIMIT :limit");
        params.put("limit", limit);
        return jdbc.sql(sql.toString()).params(params).query(this::saga).list();
    }

    @Override
    public Map<String, CurrentItem> currentItems(String bookingId) {
        Map<String, CurrentItem> items = new LinkedHashMap<>();
        jdbc.sql("""
                        SELECT item_id, item_type, supplier_id, name, location_code, window_start, window_end,
                               supplier_reference, cancelled, last_saga_id
                        FROM booking_item WHERE booking_id = :bookingId ORDER BY window_start""")
                .param("bookingId", bookingId)
                .query((rs, n) -> new CurrentItem(new ItemSnapshot(rs.getString("item_id"),
                        ItemType.valueOf(rs.getString("item_type")), rs.getString("supplier_id"), rs.getString("name"),
                        rs.getString("location_code"),
                        new TimeWindow(instant(rs, "window_start"), instant(rs, "window_end")),
                        rs.getString("supplier_reference")),
                        rs.getBoolean("cancelled"), rs.getString("last_saga_id")))
                .list()
                .forEach(item -> items.put(item.item().itemId(), item));
        return items;
    }

    // ---------------------------------------------------------------------------------------------

    private void writeOutbox(Saga saga) {
        for (SagaEvent event : saga.pendingEvents()) {
            OutboxEncoder.OutboxRow row = encoder.encode(saga, event);
            jdbc.sql("""
                            INSERT INTO outbox_event (event_id, saga_id, booking_id, topic, event_type, payload, headers, created_at)
                            VALUES (:eventId, :sagaId, :key, :topic, :type, :payload, :headers::jsonb, :createdAt)
                            ON CONFLICT (event_id) DO NOTHING""")
                    .param("eventId", row.eventId())
                    .param("sagaId", saga.id())
                    .param("key", row.key())
                    .param("topic", row.topic())
                    .param("type", row.eventType())
                    .param("payload", row.payload())
                    .param("headers", json.write(row.headers()))
                    .param("createdAt", ts(event.at()))
                    .update();
        }
    }

    /** A rebooked trip: remember what each changed item is now, for the next impact on this booking. */
    private void recordCurrentItems(Saga saga) {
        for (PlannedChange change : saga.plan()) {
            if (!change.action().changesTheTrip()) {
                continue;
            }
            ItemSnapshot now = change.action() == ChangeAction.CANCELLED || change.chosen() == null
                    ? change.original()
                    : new ItemSnapshot(change.itemId(), change.itemType(), change.chosen().supplierId(),
                    change.chosen().name(), change.original().locationCode(), change.chosen().window(),
                    change.confirmationReference());
            jdbc.sql("""
                            INSERT INTO booking_item (booking_id, item_id, item_type, supplier_id, name, location_code,
                                                      window_start, window_end, supplier_reference, cancelled,
                                                      last_saga_id, updated_at)
                            VALUES (:bookingId, :itemId, :type, :supplierId, :name, :location, :start, :end, :reference,
                                    :cancelled, :sagaId, :updatedAt)
                            ON CONFLICT (booking_id, item_id) DO UPDATE SET
                                supplier_id = EXCLUDED.supplier_id, name = EXCLUDED.name,
                                location_code = EXCLUDED.location_code, window_start = EXCLUDED.window_start,
                                window_end = EXCLUDED.window_end, supplier_reference = EXCLUDED.supplier_reference,
                                cancelled = EXCLUDED.cancelled, last_saga_id = EXCLUDED.last_saga_id,
                                updated_at = EXCLUDED.updated_at""")
                    .param("bookingId", saga.bookingId())
                    .param("itemId", now.itemId())
                    .param("type", now.type().name())
                    .param("supplierId", now.supplierId())
                    .param("name", now.name())
                    .param("location", now.locationCode())
                    .param("start", ts(now.window().start()))
                    .param("end", ts(now.window().end()))
                    .param("reference", now.supplierReference())
                    .param("cancelled", change.action() == ChangeAction.CANCELLED)
                    .param("sagaId", saga.id())
                    .param("updatedAt", ts(saga.updatedAt()))
                    .update();
        }
    }

    private Saga saga(ResultSet rs, int rowNum) throws SQLException {
        String failedStep = rs.getString("failed_step");
        String outcome = rs.getString("outcome");
        int round = rs.getInt("round");
        SagaRetry retry = round == 0 ? null : new SagaRetry(round, rs.getObject("retry_of", UUID.class),
                rs.getString("retry_requested_by"), rs.getString("retry_note"), instant(rs, "retry_requested_at"));
        return Saga.restore(
                rs.getObject("saga_id", UUID.class),
                json.request(rs.getString("request")),
                instant(rs, "created_at"),
                SagaStatus.valueOf(rs.getString("status")),
                SagaStep.valueOf(rs.getString("step")),
                rs.getInt("attempt"),
                json.plan(rs.getString("plan")),
                failedStep == null ? null : SagaStep.valueOf(failedStep),
                rs.getString("failure_reason"),
                outcome == null ? null : OutcomeStatus.valueOf(outcome),
                json.decision(rs.getString("decision")),
                rs.getLong("progress_sequence"),
                instant(rs, "next_attempt_at"),
                instant(rs, "updated_at"),
                instant(rs, "completed_at"),
                rs.getLong("version"),
                retry);
    }

    static OffsetDateTime ts(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
