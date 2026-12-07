package com.trippulse.comms.application;

import com.trippulse.comms.application.port.out.CommunicationRepository;
import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.comms.domain.GenerationMode;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryCommunicationRepository implements CommunicationRepository {

    final Map<String, CommunicationMessage> byOutcome = new ConcurrentHashMap<>();

    @Override
    public Optional<CommunicationMessage> findByOutcomeId(String outcomeId) {
        return Optional.ofNullable(byOutcome.get(outcomeId));
    }

    @Override
    public Optional<CommunicationMessage> findById(UUID messageId) {
        return byOutcome.values().stream().filter(m -> m.messageId().equals(messageId)).findFirst();
    }

    @Override
    public Saved saveIfAbsent(CommunicationMessage message) {
        CommunicationMessage existing = byOutcome.putIfAbsent(message.outcomeId(), message);
        return existing == null ? new Saved(message, true) : new Saved(existing, false);
    }

    @Override
    public List<CommunicationMessage> find(String bookingId, GenerationMode mode, int limit) {
        return byOutcome.values().stream()
                .filter(m -> bookingId == null || m.bookingId().equals(bookingId))
                .filter(m -> mode == null || m.generationMode() == mode)
                .sorted(Comparator.comparing(CommunicationMessage::generatedAt).reversed())
                .limit(limit)
                .toList();
    }

    @Override
    public Map<String, Map<String, Long>> stats() {
        return Map.of();
    }
}
