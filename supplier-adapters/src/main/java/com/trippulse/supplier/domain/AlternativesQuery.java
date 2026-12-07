package com.trippulse.supplier.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * "Find me a {@code type} at {@code locationCode} like this one, starting no earlier than
 * {@code earliestStart}."
 *
 * @param preferredSupplierId the original supplier. Its offers come first: travellers prefer a moved
 *                            slot with the same operator over a different one. May be blank.
 * @param desiredStart        start of the original item
 * @param desiredEnd          end of the original item. Hotels keep it (same check-out); other types
 *                            keep the original duration.
 * @param earliestStart       when the traveller can make it (from the impact's {@code availableFrom})
 * @param latestStart         no slot later than this
 * @param limit               maximum offers returned
 */
public record AlternativesQuery(SupplierType type, String locationCode, String preferredSupplierId,
                                Instant desiredStart, Instant desiredEnd, Instant earliestStart,
                                Instant latestStart, int limit) {

    public static final int MAX_LIMIT = 50;

    public AlternativesQuery {
        Objects.requireNonNull(type, "type");
        if (locationCode == null || locationCode.isBlank()) {
            throw new IllegalArgumentException("locationCode must not be blank");
        }
        Objects.requireNonNull(desiredStart, "desiredStart");
        Objects.requireNonNull(desiredEnd, "desiredEnd");
        if (!desiredEnd.isAfter(desiredStart)) {
            throw new IllegalArgumentException("desiredEnd must be after desiredStart");
        }
        earliestStart = earliestStart == null ? desiredStart : earliestStart;
        latestStart = latestStart == null ? earliestStart.plus(Duration.ofHours(24)) : latestStart;
        if (latestStart.isBefore(earliestStart)) {
            throw new IllegalArgumentException("latestStart must not be before earliestStart");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
        }
        preferredSupplierId = preferredSupplierId == null ? "" : preferredSupplierId.trim();
    }

    public Duration desiredDuration() {
        return Duration.between(desiredStart, desiredEnd);
    }
}
