package com.trippulse.orchestrator.adapter.out.persistence;

import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaEvent;

import java.util.Map;
import java.util.UUID;

/** Turns a saga event into an outbox row. Implemented by the outbox adapter (Avro). */
@FunctionalInterface
public interface OutboxEncoder {

    record OutboxRow(UUID eventId, String topic, String key, String eventType, byte[] payload, Map<String, String> headers) {
    }

    OutboxRow encode(Saga saga, SagaEvent event);
}
