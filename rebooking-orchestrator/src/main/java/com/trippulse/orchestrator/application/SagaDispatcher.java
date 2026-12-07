package com.trippulse.orchestrator.application;

import com.trippulse.orchestrator.application.port.out.BookingLocks;
import com.trippulse.orchestrator.application.port.out.ConcurrentSagaUpdateException;
import com.trippulse.orchestrator.application.port.out.SagaMetrics;
import com.trippulse.orchestrator.application.port.out.SagaRepository;
import com.trippulse.orchestrator.domain.Saga;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Semaphore;

/**
 * Runs sagas off the Kafka consumer thread, on virtual threads, one booking at a time.
 *
 * <ul>
 *   <li><b>Per booking, FIFO.</b> Only the oldest unfinished saga of a booking runs. A later impact
 *       on the same trip waits until the earlier one has finished (or a human decided it), so two
 *       sagas never rebook the same item at once.</li>
 *   <li><b>Across instances</b>, a Redis lock per booking keeps one worker on it.</li>
 *   <li><b>Within an instance</b>, repeated dispatches for a booking that is already being drained
 *       collapse into one extra pass instead of piling up threads.</li>
 *   <li>A semaphore caps concurrent drains so a storm cannot exhaust supplier bulkheads or the pool.</li>
 * </ul>
 */
public final class SagaDispatcher implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(SagaDispatcher.class);
    private static final int MAX_SAGAS_PER_DRAIN = 20;

    private final SagaRepository repository;
    private final SagaExecutor executor;
    private final BookingLocks locks;
    private final SagaMetrics metrics;
    private final Clock clock;
    private final ExecutorService threads;
    private final Semaphore permits;
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    private final Set<String> again = ConcurrentHashMap.newKeySet();

    public SagaDispatcher(SagaRepository repository, SagaExecutor executor, BookingLocks locks, SagaMetrics metrics,
                          Clock clock, ExecutorService threads, int maxConcurrent) {
        this.repository = repository;
        this.executor = executor;
        this.locks = locks;
        this.metrics = metrics;
        this.clock = clock;
        this.threads = threads;
        this.permits = new Semaphore(maxConcurrent);
    }

    /** Asks for the booking's sagas to be advanced soon. Cheap and safe to call repeatedly. */
    public void dispatch(String bookingId) {
        if (!running.add(bookingId)) {
            again.add(bookingId);
            return;
        }
        threads.execute(() -> loop(bookingId));
    }

    /** Recovery scan: dispatch every booking with a saga that is due (retries, crashed workers). */
    public int recover(int limit) {
        var due = repository.bookingsDue(clock.instant(), limit);
        due.forEach(this::dispatch);
        return due.size();
    }

    private void loop(String bookingId) {
        while (true) {
            again.remove(bookingId);
            try {
                permits.acquire();
                try {
                    drain(bookingId);
                } finally {
                    permits.release();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                running.remove(bookingId);
                return;
            }
            running.remove(bookingId);
            if (!again.remove(bookingId) || !running.add(bookingId)) {
                return;
            }
        }
    }

    /** Advances the booking's sagas in order until one is not finished. Package-private for tests. */
    void drain(String bookingId) {
        Optional<BookingLocks.Lock> lock = locks.tryLock(bookingId);
        if (lock.isEmpty()) {
            metrics.lockContended();
            return;
        }
        try (BookingLocks.Lock held = lock.get()) {
            for (int i = 0; i < MAX_SAGAS_PER_DRAIN; i++) {
                Optional<Saga> head = repository.headOf(bookingId);
                if (head.isEmpty() || !head.get().isDue(clock.instant())) {
                    return;
                }
                Saga after = executor.advance(head.get());
                if (!after.status().isTerminal()) {
                    return;
                }
            }
        } catch (ConcurrentSagaUpdateException e) {
            log.info("Booking {} was advanced elsewhere: {}", bookingId, e.getMessage());
        } catch (RuntimeException e) {
            // The saga stays as last saved and the recovery scan retries it; never kill the worker.
            log.error("Advancing sagas of booking {} failed; will retry", bookingId, e);
        }
    }

    @Override
    public void close() {
        threads.close();
    }
}
