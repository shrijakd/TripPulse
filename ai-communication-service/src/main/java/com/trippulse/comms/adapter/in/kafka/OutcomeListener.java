package com.trippulse.comms.adapter.in.kafka;

import com.trippulse.avro.saga.RebookingOutcome;
import com.trippulse.comms.application.port.in.GenerateCommunicationUseCase;
import com.trippulse.contracts.Topics;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;

/**
 * Consumes rebooking.outcomes. Each record is handled to the end (draft, check, store, publish)
 * before the next, so a poll is kept small (see max.poll.records): an LLM call can take seconds.
 *
 * <p>Errors: a malformed record is dead-lettered at once; a database or broker hiccup is retried
 * with backoff, then dead-lettered (see KafkaConfig). An LLM failure is never an error here: it
 * is answered with the template.
 */
public class OutcomeListener {

    private static final Logger log = LoggerFactory.getLogger(OutcomeListener.class);

    private final GenerateCommunicationUseCase useCase;

    public OutcomeListener(GenerateCommunicationUseCase useCase) {
        this.useCase = useCase;
    }

    @KafkaListener(id = "rebooking-outcomes", topics = Topics.REBOOKING_OUTCOMES,
            concurrency = "${trippulse.comms.listener-concurrency:6}")
    public void onOutcome(ConsumerRecord<String, RebookingOutcome> record) {
        RebookingOutcome outcome = record.value();
        if (outcome == null) {
            log.warn("Skipping tombstone at {}-{}@{}", record.topic(), record.partition(), record.offset());
            return;
        }
        useCase.handle(OutcomeMapping.toFacts(outcome)).ifPresent(m -> log.debug(
                "Outcome {} ({}) for booking {}: {} message {}", m.outcomeId(), m.outcomeStatus(), m.bookingId(),
                m.generationMode(), m.messageId()));
    }
}
