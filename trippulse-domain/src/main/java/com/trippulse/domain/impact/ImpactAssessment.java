package com.trippulse.domain.impact;

import com.trippulse.domain.shared.BookingId;
import com.trippulse.domain.shared.DisruptionId;
import com.trippulse.domain.shared.Preconditions;

import java.time.Instant;
import java.util.List;

/** The result of matching one disruption against one booking. Never empty: no impact means no assessment. */
public record ImpactAssessment(
        DisruptionId disruptionId,
        BookingId bookingId,
        List<AffectedItem> affectedItems,
        SeverityScore severity,
        Instant assessedAt) {

    public ImpactAssessment {
        Preconditions.requireNonNull(disruptionId, "disruptionId");
        Preconditions.requireNonNull(bookingId, "bookingId");
        Preconditions.requireNonNull(affectedItems, "affectedItems");
        Preconditions.require(!affectedItems.isEmpty(), "an assessment must affect at least one item");
        Preconditions.requireNonNull(severity, "severity");
        Preconditions.requireNonNull(assessedAt, "assessedAt");
        affectedItems = List.copyOf(affectedItems);
    }

    public List<AffectedItem> directItems() {
        return affectedItems.stream().filter(a -> a.kind() == ImpactKind.DIRECT).toList();
    }

    public List<AffectedItem> knockOnItems() {
        return affectedItems.stream().filter(a -> a.kind() == ImpactKind.KNOCK_ON).toList();
    }
}
