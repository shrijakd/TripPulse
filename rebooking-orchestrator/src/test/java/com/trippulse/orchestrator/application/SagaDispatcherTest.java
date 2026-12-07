package com.trippulse.orchestrator.application;

import com.trippulse.orchestrator.MutableClock;
import com.trippulse.orchestrator.application.port.out.BookingLocks;
import com.trippulse.orchestrator.application.port.out.SagaMetrics;
import com.trippulse.orchestrator.domain.ChangePlanner;
import com.trippulse.orchestrator.domain.OutcomeStatus;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaStatus;
import com.trippulse.domain.booking.ItemType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.trippulse.orchestrator.Fixtures.COACH;
import static com.trippulse.orchestrator.Fixtures.T0;
import static com.trippulse.orchestrator.Fixtures.TOUR;
import static com.trippulse.orchestrator.Fixtures.knockOn;
import static com.trippulse.orchestrator.Fixtures.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class SagaDispatcherTest {

    final MutableClock clock = new MutableClock(T0);
    final InMemorySagaRepository repository = new InMemorySagaRepository();
    final FakeSupplierGateway suppliers = new FakeSupplierGateway();
    final AtomicBoolean lockTaken = new AtomicBoolean();
    final BookingLocks locks = bookingId -> lockTaken.get() ? Optional.empty() : Optional.of(() -> {
    });
    final SagaExecutor executor = new SagaExecutor(repository, suppliers, new ChangePlanner(Duration.ofHours(24), 3),
            new OrchestratorSettings(3, 2, Duration.ofMillis(100), Duration.ofSeconds(1), 3, 10), SagaMetrics.NOOP, clock);
    final SagaDispatcher dispatcher = new SagaDispatcher(repository, executor, locks, SagaMetrics.NOOP, clock,
            Executors.newVirtualThreadPerTaskExecutor(), 4);

    @AfterEach
    void close() {
        dispatcher.close();
    }

    Saga create(String impactId, String bookingId, com.trippulse.orchestrator.domain.ImpactedItem item) {
        Saga saga = Saga.start(request(impactId, bookingId, item), clock.instant());
        repository.create(saga);
        return saga;
    }

    @Test
    void sagasOfOneBookingRunInArrivalOrder() {
        Saga first = create("imp-1", "BK-1", knockOn(TOUR));
        Saga second = create("imp-2", "BK-1", knockOn(COACH));

        dispatcher.drain("BK-1");

        assertThat(repository.stored(first.id()).outcome()).contains(OutcomeStatus.REBOOKED);
        assertThat(repository.stored(second.id()).outcome()).contains(OutcomeStatus.REBOOKED);
        assertThat(suppliers.calls.indexOf("confirm TOUR HLD-1")).isLessThan(suppliers.calls.indexOf("confirm COACH HLD-2"));
    }

    @Test
    void aSagaWaitingForApprovalHoldsBackLaterSagasOfTheSameBookingOnly() {
        suppliers.noOffers.add(ItemType.TOUR);
        Saga waiting = create("imp-1", "BK-1", knockOn(TOUR));
        Saga blocked = create("imp-2", "BK-1", knockOn(COACH));
        Saga other = create("imp-3", "BK-2", knockOn(COACH));

        dispatcher.drain("BK-1");
        dispatcher.drain("BK-2");

        assertThat(repository.stored(waiting.id()).status()).isEqualTo(SagaStatus.AWAITING_APPROVAL);
        assertThat(repository.stored(blocked.id()).status()).isEqualTo(SagaStatus.STARTED);
        assertThat(repository.stored(other.id()).outcome()).contains(OutcomeStatus.REBOOKED);
        assertThat(repository.bookingsDue(clock.instant(), 10)).isEmpty();
    }

    @Test
    void aBookingLockedElsewhereIsLeftForTheRecoveryScan() {
        Saga saga = create("imp-1", "BK-1", knockOn(TOUR));
        lockTaken.set(true);

        dispatcher.drain("BK-1");
        assertThat(repository.stored(saga.id()).status()).isEqualTo(SagaStatus.STARTED);

        lockTaken.set(false);
        assertThat(dispatcher.recover(10)).isEqualTo(1);
        await().atMost(Duration.ofSeconds(5)).until(() -> repository.stored(saga.id()).status().isTerminal());
    }

    @Test
    void retriesAreResumedByTheRecoveryScanOnceDue() {
        suppliers.flaky.put(ItemType.TOUR, 1);
        Saga saga = create("imp-1", "BK-1", knockOn(TOUR));

        dispatcher.drain("BK-1");
        assertThat(repository.stored(saga.id()).status()).isEqualTo(SagaStatus.RUNNING);
        assertThat(dispatcher.recover(10)).isZero();

        clock.advance(Duration.ofSeconds(1));
        assertThat(dispatcher.recover(10)).isEqualTo(1);
        await().atMost(Duration.ofSeconds(5)).until(() -> repository.stored(saga.id()).outcome().isPresent());
        assertThat(repository.stored(saga.id()).outcome()).contains(OutcomeStatus.REBOOKED);
    }

    @Test
    void manyDispatchesOfOneBookingStillRunEachSagaOnce() {
        for (int i = 0; i < 5; i++) {
            create("imp-" + i, "BK-1", knockOn(TOUR, T0.plus(Duration.ofHours(7 + i))));
        }

        for (int i = 0; i < 50; i++) {
            dispatcher.dispatch("BK-1");
        }

        await().atMost(Duration.ofSeconds(10)).until(() -> repository.list(null, "BK-1", 10).stream().allMatch(s -> s.status().isTerminal()));
        assertThat(repository.list(null, "BK-1", 10)).allSatisfy(s -> assertThat(s.outcome()).contains(OutcomeStatus.REBOOKED));
        assertThat(suppliers.callsStartingWith("hold-replay")).isEmpty();
    }
}
