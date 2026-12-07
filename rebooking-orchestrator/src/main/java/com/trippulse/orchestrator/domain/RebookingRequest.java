package com.trippulse.orchestrator.domain;

import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.impact.SeverityBand;
import com.trippulse.domain.shared.TimeWindow;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Everything the saga knows about the impact that started it. Stored with the saga, so a restart
 * or a replay never needs the original Kafka record.
 *
 * @param correlationId ties the saga's events to the disruption episode that caused them
 * @param triggeredAt   when the event that caused this assessment entered TripPulse: the alert for an
 *                      alert-triggered impact, the booking change for a booking-triggered one (a trip
 *                      booked or changed while a closure is in effect). Starts the decision-latency clock.
 *                      Never earlier than {@code disruptionIngestedAt}; defaults to it when unknown.
 */
public record RebookingRequest(String impactId, String bookingId, long bookingVersion, String disruptionId,
                               DisruptionType disruptionType, String impactKey, TimeWindow disruptionWindow,
                               SeverityBand severityBand, int severityScore, CustomerInfo customer,
                               List<ImpactedItem> items, Instant disruptionIngestedAt, Instant assessedAt,
                               String correlationId, Instant triggeredAt) {

    public RebookingRequest {
        requireText(impactId, "impactId");
        requireText(bookingId, "bookingId");
        Objects.requireNonNull(disruptionType, "disruptionType");
        Objects.requireNonNull(disruptionWindow, "disruptionWindow");
        Objects.requireNonNull(severityBand, "severityBand");
        Objects.requireNonNull(disruptionIngestedAt, "disruptionIngestedAt");
        Objects.requireNonNull(assessedAt, "assessedAt");
        customer = customer == null ? CustomerInfo.UNKNOWN : customer;
        items = List.copyOf(items);
        disruptionId = disruptionId == null ? "" : disruptionId;
        impactKey = impactKey == null ? "" : impactKey;
        correlationId = correlationId == null || correlationId.isBlank() ? impactId : correlationId;
        triggeredAt = triggeredAt == null || triggeredAt.isBefore(disruptionIngestedAt) ? disruptionIngestedAt : triggeredAt;
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
