package com.trippulse.ingestion.domain.feed;

import com.trippulse.domain.shared.FlightNumber;
import com.trippulse.domain.shared.LocationCode;
import com.trippulse.domain.shared.Preconditions;

import java.time.Instant;

/** A flight status update as an airline or aggregator would push it. */
public record FlightStatusUpdate(
        String updateId,
        String flightNumber,
        String origin,
        String destination,
        Instant scheduledDeparture,
        Instant estimatedDeparture,
        Status status,
        Instant reportedAt) implements FeedMessage {

    public enum Status { SCHEDULED, ON_TIME, DELAYED, CANCELLED, DEPARTED, LANDED }

    public FlightStatusUpdate {
        Preconditions.requireNonBlank(updateId, "updateId");
        flightNumber = FlightNumber.of(flightNumber).value();
        origin = LocationCode.of(origin).value();
        destination = LocationCode.of(destination).value();
        Preconditions.requireNonNull(scheduledDeparture, "scheduledDeparture");
        Preconditions.requireNonNull(status, "status");
        Preconditions.requireNonNull(reportedAt, "reportedAt");
        Preconditions.require(status != Status.DELAYED || estimatedDeparture != null,
                "a DELAYED update needs estimatedDeparture");
    }

    @Override
    public String sourceEventId() {
        return updateId;
    }
}
