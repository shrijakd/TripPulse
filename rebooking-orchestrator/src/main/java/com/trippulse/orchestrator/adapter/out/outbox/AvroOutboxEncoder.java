package com.trippulse.orchestrator.adapter.out.outbox;

import com.trippulse.avro.common.CustomerRef;
import com.trippulse.avro.common.RebookingOutcomeStatus;
import com.trippulse.avro.common.TimeWindow;
import com.trippulse.avro.saga.ItemChange;
import com.trippulse.avro.saga.RebookingOutcome;
import com.trippulse.avro.saga.SagaProgressEvent;
import com.trippulse.avro.saga.StepStatus;
import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import com.trippulse.orchestrator.adapter.out.persistence.OutboxEncoder;
import com.trippulse.orchestrator.domain.ChangeAction;
import com.trippulse.orchestrator.domain.ImpactedItem;
import com.trippulse.orchestrator.domain.OutcomeStatus;
import com.trippulse.orchestrator.domain.PlannedChange;
import com.trippulse.orchestrator.domain.RebookingRequest;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaEvent;
import org.apache.avro.specific.SpecificRecordBase;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Saga events to Avro, stored in the outbox as Avro single-object encoding (schema fingerprint plus
 * binary). The relay decodes them with the generated classes and the Confluent serializer then
 * publishes them with their Schema Registry id, like every other TripPulse event.
 */
public final class AvroOutboxEncoder implements OutboxEncoder {

    public static final String SOURCE = "rebooking-orchestrator";
    public static final String SAGA_ID_HEADER = "tp-saga-id";

    private final Supplier<Map<String, String>> traceContext;

    /**
     * @param traceContext the current trace context as headers, stored with each row so the relay
     *                     can continue the saga's trace when it publishes the event later
     */
    public AvroOutboxEncoder(Supplier<Map<String, String>> traceContext) {
        this.traceContext = Objects.requireNonNull(traceContext, "traceContext");
    }

    /** Without tracing (tests). */
    public AvroOutboxEncoder() {
        this(Map::of);
    }

    @Override
    public OutboxRow encode(Saga saga, SagaEvent event) {
        return switch (event) {
            case SagaEvent.Progress p -> row(saga, event, Topics.SAGA_PROGRESS, progress(saga, p));
            case SagaEvent.Finished f -> row(saga, event, Topics.REBOOKING_OUTCOMES, outcome(saga, f));
        };
    }

    static SagaProgressEvent progress(Saga saga, SagaEvent.Progress p) {
        return SagaProgressEvent.newBuilder()
                .setEventId(p.eventId().toString())
                .setSagaId(saga.id().toString())
                .setBookingId(saga.bookingId())
                .setImpactId(saga.impactId())
                .setStep(com.trippulse.avro.common.SagaStep.valueOf(p.step().name()))
                .setStepStatus(StepStatus.valueOf(p.stepStatus().name()))
                .setSagaStatus(com.trippulse.avro.common.SagaStatus.valueOf(p.sagaStatus().name()))
                .setAttempt(p.attempt())
                .setDetail(p.detail())
                .setSequence(p.sequence())
                .setOccurredAt(p.at())
                .build();
    }

    static RebookingOutcome outcome(Saga saga, SagaEvent.Finished f) {
        RebookingRequest r = saga.request();
        return RebookingOutcome.newBuilder()
                .setOutcomeId(f.eventId().toString())
                .setSagaId(saga.id().toString())
                .setBookingId(saga.bookingId())
                .setImpactId(saga.impactId())
                .setDisruptionId(r.disruptionId())
                .setDisruptionType(com.trippulse.avro.common.DisruptionType.valueOf(r.disruptionType().name()))
                .setDisruptionScopeKey(r.impactKey())
                .setDisruptionWindow(window(r.disruptionWindow()))
                .setSeverityBand(com.trippulse.avro.common.SeverityBand.valueOf(r.severityBand().name()))
                .setStatus(RebookingOutcomeStatus.valueOf(f.outcome().name()))
                .setCustomer(new CustomerRef(r.customer().customerId(), r.customer().displayName(),
                        r.customer().preferredLanguage()))
                .setChanges(changes(saga, f.outcome()))
                .setFailedStep(f.failedStep() == null ? null : com.trippulse.avro.common.SagaStep.valueOf(f.failedStep().name()))
                .setFailureReason(f.failureReason())
                .setDisruptionIngestedAt(r.disruptionIngestedAt())
                .setDecidedAt(f.at())
                .build();
    }

    /**
     * What actually happened to each affected item. Only a REBOOKED saga changed anything: for every
     * other outcome the trip is as it was, so every item is reported UNCHANGED.
     */
    private static List<ItemChange> changes(Saga saga, OutcomeStatus outcome) {
        List<ItemChange> changes = new ArrayList<>();
        if (saga.plan().isEmpty()) {
            for (ImpactedItem item : saga.request().items()) {
                changes.add(unchanged(PlannedChange.unchanged(item.item(), "")));
            }
            return changes;
        }
        for (PlannedChange change : saga.plan()) {
            if (outcome != OutcomeStatus.REBOOKED || !change.action().changesTheTrip()) {
                changes.add(unchanged(change));
            } else if (change.action() == ChangeAction.CANCELLED) {
                changes.add(base(change, com.trippulse.avro.saga.ChangeAction.CANCELLED).build());
            } else {
                changes.add(base(change, com.trippulse.avro.saga.ChangeAction.valueOf(change.action().name()))
                        .setNewSupplierId(change.chosen().supplierId())
                        .setNewName(change.chosen().name())
                        .setNewWindow(window(change.chosen().window()))
                        .setNewSupplierReference(change.confirmationReference())
                        .build());
            }
        }
        return changes;
    }

    private static ItemChange unchanged(PlannedChange change) {
        return base(change, com.trippulse.avro.saga.ChangeAction.UNCHANGED).build();
    }

    private static ItemChange.Builder base(PlannedChange change, com.trippulse.avro.saga.ChangeAction action) {
        return ItemChange.newBuilder()
                .setItemId(change.itemId())
                .setItemType(com.trippulse.avro.common.ItemType.valueOf(change.itemType().name()))
                .setAction(action)
                .setOriginalSupplierId(change.original().supplierId())
                .setOriginalName(change.original().name())
                .setOriginalWindow(window(change.original().window()))
                .setNewSupplierId(null)
                .setNewName(null)
                .setNewWindow(null)
                .setNewSupplierReference(null);
    }

    private static TimeWindow window(com.trippulse.domain.shared.TimeWindow w) {
        return new TimeWindow(w.start(), w.end());
    }

    private OutboxRow row(Saga saga, SagaEvent event, String topic, SpecificRecordBase record) {
        Map<String, String> headers = new LinkedHashMap<>(traceContext.get());
        headers.put(TripPulseHeaders.IDEMPOTENCY_KEY, event.eventId().toString());
        headers.put(TripPulseHeaders.CORRELATION_ID, saga.request().correlationId());
        headers.put(TripPulseHeaders.SOURCE_SERVICE, SOURCE);
        headers.put(SAGA_ID_HEADER, saga.id().toString());
        return new OutboxRow(event.eventId(), topic, saga.bookingId(), record.getClass().getSimpleName(), bytes(record), headers);
    }

    private static byte[] bytes(SpecificRecordBase record) {
        try {
            ByteBuffer buffer = switch (record) {
                case SagaProgressEvent e -> e.toByteBuffer();
                case RebookingOutcome o -> o.toByteBuffer();
                default -> throw new IllegalArgumentException("not an outbox event: " + record.getClass());
            };
            byte[] out = new byte[buffer.remaining()];
            buffer.get(out);
            return out;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Decodes a payload written by this class. */
    public static SpecificRecordBase decode(String eventType, byte[] payload) {
        try {
            return switch (eventType) {
                case "SagaProgressEvent" -> SagaProgressEvent.fromByteBuffer(ByteBuffer.wrap(payload));
                case "RebookingOutcome" -> RebookingOutcome.fromByteBuffer(ByteBuffer.wrap(payload));
                default -> throw new IllegalArgumentException("unknown outbox event type " + eventType);
            };
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
