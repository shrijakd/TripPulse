package com.trippulse.orchestrator.application.port.out;

import com.trippulse.orchestrator.domain.CurrentItem;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Saga state plus its outbox. Every write stores the saga's new state and its pending events in
 * one database transaction.
 */
public interface SagaRepository {

    /** Inserts a new saga. Returns false if a saga for the same impact already exists. */
    boolean create(Saga saga);

    /**
     * Saves the saga if nobody changed it since it was loaded, then calls {@link Saga#markPersisted}.
     * A saga that just finished as REBOOKED also updates the booking's current items.
     *
     * @throws ConcurrentSagaUpdateException if the stored version moved on
     */
    void save(Saga saga);

    Optional<Saga> find(UUID sagaId);

    /** The oldest unfinished saga of a booking. Sagas of one booking run strictly in arrival order. */
    Optional<Saga> headOf(String bookingId);

    /** Bookings whose oldest unfinished saga can make progress now. */
    List<String> bookingsDue(Instant now, int limit);

    List<Saga> list(SagaStatus status, String bookingId, int limit);

    /** Items earlier sagas changed, by item id. */
    Map<String, CurrentItem> currentItems(String bookingId);
}
