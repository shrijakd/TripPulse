package com.trippulse.orchestrator.application.port.out;

import java.util.Optional;

/**
 * A short-lived lock per booking across orchestrator instances. An efficiency measure: the
 * saga's version column is what guarantees correctness if a lock ever expires early.
 */
public interface BookingLocks {

    Optional<Lock> tryLock(String bookingId);

    interface Lock extends AutoCloseable {
        @Override
        void close();
    }
}
