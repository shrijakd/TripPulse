package com.trippulse.ingestion.domain.feed;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.shared.Preconditions;
import com.trippulse.domain.shared.SupplierId;

import java.time.Instant;

/**
 * A supplier announcing it is closed (strike, maintenance, force majeure) or open again.
 *
 * @param closedFrom null means "from now" (the report time)
 * @param reopensAt  null means "until further notice"
 */
public record SupplierStatusUpdate(
        String updateId,
        String supplierId,
        ItemType supplierType,
        Status status,
        Instant closedFrom,
        Instant reopensAt,
        String reason,
        Instant reportedAt) implements FeedMessage {

    public enum Status { OPEN, CLOSED }

    public SupplierStatusUpdate {
        Preconditions.requireNonBlank(updateId, "updateId");
        supplierId = SupplierId.of(supplierId).value();
        Preconditions.requireNonNull(supplierType, "supplierType");
        Preconditions.requireNonNull(status, "status");
        Preconditions.requireNonNull(reportedAt, "reportedAt");
        reason = reason == null ? "" : reason;
        Instant from = closedFrom == null ? reportedAt : closedFrom;
        Preconditions.require(reopensAt == null || reopensAt.isAfter(from), "reopensAt must be after closedFrom");
    }

    @Override
    public String sourceEventId() {
        return updateId;
    }
}
