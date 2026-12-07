package com.trippulse.orchestrator.adapter.out.outbox;

import com.trippulse.avro.saga.ChangeAction;
import com.trippulse.avro.saga.RebookingOutcome;
import com.trippulse.avro.saga.SagaProgressEvent;
import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import com.trippulse.domain.shared.TimeWindow;
import com.trippulse.orchestrator.adapter.out.persistence.OutboxEncoder.OutboxRow;
import com.trippulse.orchestrator.domain.Candidate;
import com.trippulse.orchestrator.domain.PlannedChange;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaEvent;
import com.trippulse.orchestrator.domain.SagaStep;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static com.trippulse.orchestrator.Fixtures.AVAILABLE;
import static com.trippulse.orchestrator.Fixtures.FLIGHT;
import static com.trippulse.orchestrator.Fixtures.T0;
import static com.trippulse.orchestrator.Fixtures.TOUR;
import static com.trippulse.orchestrator.Fixtures.flightDelayed;
import static com.trippulse.orchestrator.Fixtures.knockOn;
import static com.trippulse.orchestrator.Fixtures.request;
import static org.assertj.core.api.Assertions.assertThat;

class AvroOutboxEncoderTest {

    final AvroOutboxEncoder encoder = new AvroOutboxEncoder();

    @Test
    void progressEventsRoundTripWithHeadersAndBookingKey() {
        Saga saga = Saga.start(request("imp-1", knockOn(TOUR)), T0);

        OutboxRow row = encoder.encode(saga, saga.pendingEvents().getFirst());

        assertThat(row.topic()).isEqualTo(Topics.SAGA_PROGRESS);
        assertThat(row.key()).isEqualTo("BK-1");
        assertThat(row.headers()).containsEntry(TripPulseHeaders.CORRELATION_ID, "episode-1")
                .containsEntry(TripPulseHeaders.IDEMPOTENCY_KEY, row.eventId().toString())
                .containsEntry(TripPulseHeaders.SOURCE_SERVICE, "rebooking-orchestrator");
        SagaProgressEvent event = (SagaProgressEvent) AvroOutboxEncoder.decode(row.eventType(), row.payload());
        assertThat(event.getSagaId()).isEqualTo(saga.id().toString());
        assertThat(event.getStep().name()).isEqualTo("FIND_ALTERNATIVES");
        assertThat(event.getStepStatus().name()).isEqualTo("STARTED");
        assertThat(event.getSequence()).isEqualTo(1);
        assertThat(event.getOccurredAt()).isEqualTo(T0);
    }

    @Test
    void aRebookedOutcomeReportsEveryItemAndTheNewReservations() {
        Saga saga = Saga.start(request("imp-1", flightDelayed(), knockOn(TOUR)), T0);
        Candidate offer = new Candidate("OFR-1", "TOUR-OTHER", "Trastevere food walk",
                new TimeWindow(AVAILABLE, AVAILABLE.plus(Duration.ofHours(3))));
        PlannedChange tour = PlannedChange.move(TOUR, List.of(offer), "").held(offer, "HLD-1").confirmed("CNF-T-1").originalWasCancelled();
        saga.beginAttempt(T0);
        saga.planned(List.of(PlannedChange.unchanged(FLIGHT, "airline"), tour), 3, T0);
        for (int i = 0; i < 5; i++) {
            saga.beginAttempt(T0);
            saga.stepSucceeded("ok", T0.plusSeconds(1));
        }
        SagaEvent finished = saga.pendingEvents().getLast();

        OutboxRow row = encoder.encode(saga, finished);
        RebookingOutcome outcome = (RebookingOutcome) AvroOutboxEncoder.decode(row.eventType(), row.payload());

        assertThat(row.topic()).isEqualTo(Topics.REBOOKING_OUTCOMES);
        assertThat(outcome.getStatus().name()).isEqualTo("REBOOKED");
        assertThat(outcome.getCustomer().getDisplayName()).isEqualTo("Ada Lovelace");
        assertThat(outcome.getDisruptionIngestedAt()).isEqualTo(T0.minusSeconds(2));
        assertThat(outcome.getDecidedAt()).isEqualTo(T0.plusSeconds(1));
        assertThat(outcome.getChanges()).hasSize(2);
        assertThat(outcome.getChanges().get(0).getAction()).isEqualTo(ChangeAction.UNCHANGED);
        var changed = outcome.getChanges().get(1);
        assertThat(changed.getAction()).isEqualTo(ChangeAction.REPLACED);
        assertThat(changed.getNewName()).isEqualTo("Trastevere food walk");
        assertThat(changed.getNewSupplierReference()).isEqualTo("CNF-T-1");
        assertThat(changed.getNewWindow().getStart()).isEqualTo(AVAILABLE);
        assertThat(outcome.getFailedStep()).isNull();
    }

    @Test
    void aRolledBackOutcomeReportsNothingChangedAndWhy() {
        Saga saga = Saga.start(request("imp-1", knockOn(TOUR)), T0);
        saga.beginAttempt(T0);
        saga.stepFailed("suppliers down", false, null, 3, T0);
        saga.beginAttempt(T0);
        saga.compensated(T0);

        RebookingOutcome outcome = AvroOutboxEncoder.outcome(saga, (SagaEvent.Finished) saga.pendingEvents().getLast());

        assertThat(outcome.getStatus().name()).isEqualTo("ROLLED_BACK");
        assertThat(outcome.getFailedStep().name()).isEqualTo(SagaStep.FIND_ALTERNATIVES.name());
        assertThat(outcome.getFailureReason()).isEqualTo("suppliers down");
        assertThat(outcome.getChanges()).singleElement().satisfies(c -> assertThat(c.getAction()).isEqualTo(ChangeAction.UNCHANGED));
    }
}
