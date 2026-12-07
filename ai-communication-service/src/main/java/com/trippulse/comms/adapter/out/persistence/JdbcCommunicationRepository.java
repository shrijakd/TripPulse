package com.trippulse.comms.adapter.out.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trippulse.comms.application.port.out.CommunicationRepository;
import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.comms.domain.CommunicationMessage.AgentSummary;
import com.trippulse.comms.domain.CommunicationMessage.CustomerMessage;
import com.trippulse.comms.domain.FallbackReason;
import com.trippulse.comms.domain.GenerationMode;
import com.trippulse.comms.domain.OutcomeStatus;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Postgres message log. JSONB for the message parts: they are read whole, never queried by field. */
public class JdbcCommunicationRepository implements CommunicationRepository {

    private static final String COLUMNS = """
            message_id, outcome_id, saga_id, booking_id, outcome_status, generation_mode, fallback_reason,
            model, guardrail_violations::text AS guardrail_violations, llm_latency_ms,
            customer_message::text AS customer_message, agent_summary::text AS agent_summary, generated_at""";

    private final JdbcClient jdbc;
    private final ObjectMapper json;

    public JdbcCommunicationRepository(JdbcClient jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public Optional<CommunicationMessage> findByOutcomeId(String outcomeId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM communication WHERE outcome_id = :id")
                .param("id", outcomeId)
                .query(this::map)
                .optional();
    }

    @Override
    public Optional<CommunicationMessage> findById(UUID messageId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM communication WHERE message_id = :id")
                .param("id", messageId)
                .query(this::map)
                .optional();
    }

    @Override
    public Saved saveIfAbsent(CommunicationMessage m) {
        int inserted = jdbc.sql("""
                        INSERT INTO communication (message_id, outcome_id, saga_id, booking_id, outcome_status,
                            generation_mode, fallback_reason, model, guardrail_violations, llm_latency_ms,
                            customer_message, agent_summary, generated_at)
                        VALUES (:messageId, :outcomeId, :sagaId, :bookingId, :status, :mode, :reason, :model,
                            CAST(:violations AS jsonb), :latency, CAST(:customer AS jsonb), CAST(:agent AS jsonb),
                            :generatedAt)
                        ON CONFLICT (outcome_id) DO NOTHING""")
                .param("messageId", m.messageId())
                .param("outcomeId", m.outcomeId())
                .param("sagaId", m.sagaId())
                .param("bookingId", m.bookingId())
                .param("status", m.outcomeStatus().name())
                .param("mode", m.generationMode().name())
                .param("reason", m.fallbackReason() == null ? null : m.fallbackReason().name())
                .param("model", m.model())
                .param("violations", write(m.guardrailViolations()))
                .param("latency", m.llmLatencyMs())
                .param("customer", write(m.customerMessage()))
                .param("agent", write(m.agentSummary()))
                .param("generatedAt", Timestamp.from(m.generatedAt()))
                .update();
        if (inserted == 1) {
            return new Saved(m, true);
        }
        return new Saved(findByOutcomeId(m.outcomeId()).orElseThrow(
                () -> new IllegalStateException("conflict on outcome " + m.outcomeId() + " but no row found")), false);
    }

    @Override
    public List<CommunicationMessage> find(String bookingId, GenerationMode mode, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                         FROM communication
                        WHERE (CAST(:bookingId AS text) IS NULL OR booking_id = :bookingId)
                          AND (CAST(:mode AS text) IS NULL OR generation_mode = :mode)
                        ORDER BY generated_at DESC
                        LIMIT :limit""")
                .param("bookingId", bookingId)
                .param("mode", mode == null ? null : mode.name())
                .param("limit", limit)
                .query(this::map)
                .list();
    }

    @Override
    public Map<String, Map<String, Long>> stats() {
        Map<String, Map<String, Long>> stats = new LinkedHashMap<>();
        stats.put("byMode", counts("SELECT generation_mode AS k, count(*) AS n FROM communication GROUP BY 1 ORDER BY 2 DESC"));
        stats.put("byFallbackReason", counts("""
                SELECT fallback_reason AS k, count(*) AS n FROM communication
                 WHERE fallback_reason IS NOT NULL GROUP BY 1 ORDER BY 2 DESC"""));
        // Violations are stored as "RULE field: detail"; count by rule.
        stats.put("byGuardrailRule", counts("""
                SELECT split_part(v, ' ', 1) AS k, count(*) AS n
                  FROM communication, jsonb_array_elements_text(guardrail_violations) AS v
                 GROUP BY 1 ORDER BY 2 DESC"""));
        stats.put("byOutcomeStatus", counts("SELECT outcome_status AS k, count(*) AS n FROM communication GROUP BY 1 ORDER BY 2 DESC"));
        return stats;
    }

    private Map<String, Long> counts(String sql) {
        Map<String, Long> counts = new LinkedHashMap<>();
        jdbc.sql(sql).query((rs, i) -> counts.put(rs.getString("k"), rs.getLong("n"))).list();
        return counts;
    }

    private CommunicationMessage map(ResultSet rs, int row) throws SQLException {
        String reason = rs.getString("fallback_reason");
        Long latency = rs.getObject("llm_latency_ms", Long.class);
        return new CommunicationMessage(
                rs.getObject("message_id", UUID.class),
                rs.getString("outcome_id"),
                rs.getString("saga_id"),
                rs.getString("booking_id"),
                OutcomeStatus.valueOf(rs.getString("outcome_status")),
                read(rs.getString("customer_message"), new TypeReference<CustomerMessage>() { }),
                read(rs.getString("agent_summary"), new TypeReference<AgentSummary>() { }),
                GenerationMode.valueOf(rs.getString("generation_mode")),
                reason == null ? null : FallbackReason.valueOf(reason),
                rs.getString("model"),
                read(rs.getString("guardrail_violations"), new TypeReference<List<String>>() { }),
                latency,
                rs.getTimestamp("generated_at").toInstant());
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot serialise " + value.getClass().getSimpleName(), e);
        }
    }

    private <T> T read(String text, TypeReference<T> type) {
        try {
            return json.readValue(text, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("corrupt JSON in the message log", e);
        }
    }
}
