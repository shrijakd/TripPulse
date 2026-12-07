package com.trippulse.ingestion.simulator;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Holds the anchor instant that seeded bookings and scenario runs share.
 *
 * <p>Seeding sets the anchor. A scenario run reuses it, so "AZ0203 departs anchor + 4h" means the
 * same instant in the bookings and in the delay alert. With no seeding yet, the current hour is used.
 * In-memory on purpose: this is demo state, not business state.
 */
public final class DemoWorld {

    private final AtomicReference<Instant> anchor = new AtomicReference<>();

    public Instant anchor(Instant now) {
        Instant seeded = anchor.get();
        return seeded != null ? seeded : now.truncatedTo(ChronoUnit.HOURS);
    }

    public Optional<Instant> seededAnchor() {
        return Optional.ofNullable(anchor.get());
    }

    public void reanchor(Instant newAnchor) {
        anchor.set(newAnchor);
    }
}
