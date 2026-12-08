package com.trippulse.dashboard.adapter.in.kafka;

import com.trippulse.avro.comms.CommunicationGenerated;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.disruption.FlightStatusDetails;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.avro.saga.RebookingOutcome;
import com.trippulse.avro.saga.SagaProgressEvent;
import com.trippulse.dashboard.domain.OpsEvent;
import com.trippulse.dashboard.domain.OpsEvent.DisruptionObserved;
import com.trippulse.dashboard.domain.OpsEvent.ImpactObserved;
import com.trippulse.dashboard.domain.OpsEvent.MessageGenerated;
import com.trippulse.dashboard.domain.OpsEvent.OutcomeDecided;
import com.trippulse.dashboard.domain.OpsEvent.SagaProgressed;
import com.trippulse.dashboard.domain.Places;

import java.util.List;
import java.util.Optional;

/**
 * Avro records to dashboard events. Only what the screen shows is kept: no message bodies, no
 * itinerary details, no customer ids beyond the display name the agents already see elsewhere.
 */
public final class AvroOpsMapping {

    private AvroOpsMapping() {
    }

    /** Empty for a record type the dashboard does not display. */
    public static Optional<OpsEvent> toEvent(Object value) {
        return Optional.ofNullable(switch (value) {
            case DisruptionEvent e -> disruption(e);
            case ImpactedBooking e -> impact(e);
            case SagaProgressEvent e -> progress(e);
            case RebookingOutcome e -> outcome(e);
            case CommunicationGenerated e -> message(e);
            case null, default -> null;
        });
    }

    static DisruptionObserved disruption(DisruptionEvent e) {
        String origin = null;
        String destination = null;
        if (e.getDetails() instanceof FlightStatusDetails flight) {
            origin = flight.getOrigin();
            destination = flight.getDestination();
        }
        String scopeType = e.getScope().getScopeType().name();
        String key = e.getScope().getKey();
        return new DisruptionObserved(e.getEventId(), key, scopeType, e.getType().name(), e.getAlertLevel().name(),
                e.getWindow().getStart(), e.getWindow().getEnd(), e.getDescription(),
                Places.forDisruption(scopeType, key, origin, destination), e.getSource().name(), e.getOccurredAt());
    }

    static ImpactObserved impact(ImpactedBooking e) {
        String customer = e.getCustomer() == null ? null : e.getCustomer().getDisplayName();
        String language = e.getCustomer() == null ? null : e.getCustomer().getPreferredLanguage();
        return new ImpactObserved(e.getImpactId(), e.getBookingId(), customer, language, e.getDisruptionId(),
                e.getImpactKey(), e.getDisruptionType().name(), e.getSeverityBand().name(), e.getSeverityScore(),
                e.getAffectedItems().size(), e.getAssessedAt());
    }

    static SagaProgressed progress(SagaProgressEvent e) {
        return new SagaProgressed(e.getSagaId(), e.getBookingId(), e.getImpactId(), e.getStep().name(),
                e.getStepStatus().name(), e.getSagaStatus().name(), e.getAttempt(), e.getDetail(), e.getSequence(),
                e.getOccurredAt());
    }

    static OutcomeDecided outcome(RebookingOutcome e) {
        return new OutcomeDecided(e.getOutcomeId(), e.getSagaId(), e.getBookingId(), e.getImpactId(),
                e.getStatus().name(), e.getFailedStep() == null ? null : e.getFailedStep().name(), e.getFailureReason(),
                e.getCustomer().getDisplayName(), e.getDecidedAt());
    }

    static MessageGenerated message(CommunicationGenerated e) {
        return new MessageGenerated(e.getMessageId(), e.getSagaId(), e.getBookingId(), e.getOutcomeStatus().name(),
                e.getGenerationMode().name(), e.getFallbackReason(), e.getCustomerMessage().getLanguage(),
                e.getCustomerMessage().getSubject(), e.getAgentSummary().getHeadline(),
                List.copyOf(e.getAgentSummary().getRiskFlags()), e.getGeneratedAt());
    }
}
