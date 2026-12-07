package com.trippulse.ingestion.domain.normalize;

import com.trippulse.domain.booking.ItemType;

import java.time.Instant;

/**
 * Source-specific facts kept next to the normalised disruption. They travel in the event so that
 * later services (and the AI writer) can cite exact facts instead of inventing them.
 */
public sealed interface DisruptionDetails {

    record Flight(String flightNumber, String origin, String destination, Instant scheduledDeparture,
                  Instant estimatedDeparture, int delayMinutes) implements DisruptionDetails {
    }

    record Weather(String phenomenon, String headline, Integer windSpeedKph) implements DisruptionDetails {
    }

    record Supplier(String supplierId, ItemType supplierType, String reason, Instant reopensAt)
            implements DisruptionDetails {
    }
}
