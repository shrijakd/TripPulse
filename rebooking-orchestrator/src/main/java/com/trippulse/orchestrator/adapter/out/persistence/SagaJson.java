package com.trippulse.orchestrator.adapter.out.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.trippulse.orchestrator.domain.ApprovalDecision;
import com.trippulse.orchestrator.domain.PlannedChange;
import com.trippulse.orchestrator.domain.RebookingRequest;

import java.util.List;
import java.util.Map;

/**
 * JSON for the saga's JSONB columns. The domain records serialise as they are: their components
 * are the stored format, and their constructors validate on the way back in.
 *
 * <p>Unknown properties are ignored when reading, so a field removed in a later version does not
 * break old rows.
 */
final class SagaJson {

    private static final TypeReference<List<PlannedChange>> PLAN = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, String>> HEADERS = new TypeReference<>() {
    };

    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    String write(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot serialise " + value.getClass().getSimpleName(), e);
        }
    }

    RebookingRequest request(String json) {
        return read(json, new TypeReference<>() {
        });
    }

    List<PlannedChange> plan(String json) {
        return read(json, PLAN);
    }

    ApprovalDecision decision(String json) {
        return json == null ? null : read(json, new TypeReference<>() {
        });
    }

    Map<String, String> headers(String json) {
        return read(json, HEADERS);
    }

    private <T> T read(String json, TypeReference<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot read stored " + type.getType(), e);
        }
    }
}
