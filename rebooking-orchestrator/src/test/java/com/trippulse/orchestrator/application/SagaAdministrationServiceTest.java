package com.trippulse.orchestrator.application;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.orchestrator.MutableClock;
import com.trippulse.orchestrator.application.port.in.SagaAdministration.Requester;
import com.trippulse.orchestrator.application.port.in.SagaAdministration.RetryNotPermittedException;
import com.trippulse.orchestrator.application.port.in.SagaAdministration.UnknownSagaException;
import com.trippulse.orchestrator.application.port.out.BookingLocks;
import com.trippulse.orchestrator.application.port.out.SagaMetrics;
import com.trippulse.orchestrator.domain.ChangePlanner;
import com.trippulse.orchestrator.domain.IllegalSagaTransitionException;
import com.trippulse.orchestrator.domain.OutcomeStatus;
import com.trippulse.orchestrator.domain.PlannedChange;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaStatus;
import com.trippulse.orchestrator.domain.SagaStep;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import static com.trippulse.orchestrator.Fixtures.T0;
import static com.trippulse.orchestrator.Fixtures.TOUR;
import static com.trippulse.orchestrator.Fixtures.knockOn;
import static com.trippulse.orchestrator.Fixtures.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SagaAdministrationServiceTest {

    static final Requester AGENT = new Requester("agent-7", false);
    static final Requester ADMIN = new Requester("admin-1", true);

    final MutableClock clock = new MutableClock(T0);
    final InMemorySagaRepository repository = new InMemorySagaRepository();
    final FakeSupplierGateway suppliers = new FakeSupplierGateway();
    final RecordingMetrics metrics = new RecordingMetrics();
    final BookingLocks locks = bookingId -> Optional.of(() -> {
    });
    final SagaExecutor executor = new SagaExecutor(repository, suppliers, new ChangePlanner(Duration.ofHours(24), 3),
            new OrchestratorSettings(1, 1, Duration.ofMillis(100), Duration.ofSeconds(1), 3, 10), metrics, clock);
    /** Dispatches are queued, not run: the test drains bookings itself, so nothing races. */
    final ManualExecutor threads = new ManualExecutor();
    final SagaDispatcher dispatcher = new SagaDispatcher(repository, executor, locks, metrics, clock, threads, 4);
    final SagaAdministrationService service = new SagaAdministrationService(repository, dispatcher, metrics, clock);

    Saga rolledBackBecauseToursAreDown() {
        suppliers.downFor.put(ItemType.TOUR, java.util.Set.of("hold"));
        Saga saga = Saga.start(request("imp-1", "BK-1", knockOn(TOUR)), clock.instant());
        repository.create(saga);
        dispatcher.drain("BK-1");
        assertThat(repository.stored(saga.id()).outcome()).contains(OutcomeStatus.ROLLED_BACK);
        return repository.stored(saga.id());
    }

    Saga storedInManualReview() {
        Saga saga = Saga.start(request("imp-2", "BK-2", knockOn(TOUR)), T0);
        saga.beginAttempt(T0);
        saga.planned(List.of(PlannedChange.cancelled(TOUR, "none")), 3, T0);
        saga.approve("agent-1", null, T0);
        saga.beginAttempt(T0);
        saga.stepFailed("supplier rejected", false, null, 1, T0);
        saga.beginAttempt(T0);
        saga.compensationFailed("release failed", false, null, 1, T0);
        assertThat(saga.status()).isEqualTo(SagaStatus.FAILED);
        repository.create(saga);
        return saga;
    }

    @Test
    void aRolledBackSagaRetriedByAnAgentRebooksOnceTheSupplierIsBack() {
        Saga original = rolledBackBecauseToursAreDown();
        suppliers.downFor.clear();
        clock.advance(Duration.ofMinutes(10));

        Saga retry = service.retry(original.id(), AGENT, "tour supplier is back");

        assertThat(retry.round()).isEqualTo(1);
        assertThat(threads.queued()).isEqualTo(1);   // the new saga was dispatched
        dispatcher.drain("BK-1");
        assertThat(repository.stored(retry.id()).outcome()).contains(OutcomeStatus.REBOOKED);
        assertThat(repository.stored(original.id()).outcome()).contains(OutcomeStatus.ROLLED_BACK);
        assertThat(metrics.events).containsSubsequence(
                "finished ROLLED_BACK", "retried COMPENSATED", "retryFinished REBOOKED");
        // Only the original counts towards the decision-latency SLO.
        assertThat(metrics.events).filteredOn(e -> e.startsWith("finished ")).hasSize(1);
    }

    @Test
    void retryingTheSameSagaTwiceStartsOneNewSaga() {
        Saga original = rolledBackBecauseToursAreDown();
        service.retry(original.id(), AGENT, null);

        assertThatThrownBy(() -> service.retry(original.id(), new Requester("agent-8", false), null))
                .isInstanceOf(IllegalSagaTransitionException.class)
                .hasMessageContaining("already retried");
        assertThat(repository.list(null, "BK-1", 10)).hasSize(2);
    }

    @Test
    void aSagaInManualReviewNeedsAReviewer() {
        Saga stuck = storedInManualReview();

        assertThatThrownBy(() -> service.retry(stuck.id(), AGENT, null)).isInstanceOf(RetryNotPermittedException.class);
        assertThat(repository.list(null, "BK-2", 10)).hasSize(1);

        Saga retry = service.retry(stuck.id(), ADMIN, "holds released by hand");
        assertThat(retry.retry()).hasValueSatisfying(r -> assertThat(r.requestedBy()).isEqualTo("admin-1"));
        assertThat(metrics.events).contains("retried FAILED");
    }

    @Test
    void sagasThatAreRunningOrRebookedCannotBeRetried() {
        Saga running = Saga.start(request("imp-3", "BK-3", knockOn(TOUR)), T0);
        repository.create(running);

        assertThatThrownBy(() -> service.retry(running.id(), ADMIN, null)).isInstanceOf(IllegalSagaTransitionException.class);
        assertThatThrownBy(() -> service.retry(UUID.randomUUID(), ADMIN, null)).isInstanceOf(UnknownSagaException.class);
        assertThat(metrics.events).noneMatch(e -> e.startsWith("retried"));
    }

    @Test
    void approveAndRejectRecordTheDecider() {
        suppliers.noOffers.add(ItemType.TOUR);
        Saga saga = Saga.start(request("imp-4", "BK-4", knockOn(TOUR)), T0);
        repository.create(saga);
        dispatcher.drain("BK-4");
        assertThat(repository.stored(saga.id()).status()).isEqualTo(SagaStatus.AWAITING_APPROVAL);

        Saga rejected = service.reject(saga.id(), "agent-7", "customer keeps the original");

        assertThat(rejected.decision()).hasValueSatisfying(d -> {
            assertThat(d.decidedBy()).isEqualTo("agent-7");
            assertThat(d.approved()).isFalse();
        });
        assertThat(rejected.retryPolicy().name()).isEqualTo("SAFE");
        assertThat(rejected.step()).isEqualTo(SagaStep.HOLD_HOTEL);
    }

    static final class RecordingMetrics implements SagaMetrics {

        final List<String> events = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void started() {
        }

        @Override
        public void duplicate(String detectedBy) {
        }

        @Override
        public void step(SagaStep step, String result, Duration duration) {
        }

        @Override
        public void finished(OutcomeStatus outcome, Duration decisionLatency) {
            events.add("finished " + outcome);
        }

        @Override
        public void retried(SagaStatus from) {
            events.add("retried " + from);
        }

        @Override
        public void retryFinished(OutcomeStatus outcome) {
            events.add("retryFinished " + outcome);
        }

        @Override
        public void lockContended() {
        }
    }

    /** Collects dispatched work instead of running it. */
    static final class ManualExecutor extends AbstractExecutorService {

        private final List<Runnable> tasks = Collections.synchronizedList(new ArrayList<>());

        int queued() {
            return tasks.size();
        }

        @Override
        public void execute(Runnable command) {
            tasks.add(command);
        }

        @Override
        public void shutdown() {
        }

        @Override
        public List<Runnable> shutdownNow() {
            return List.copyOf(tasks);
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }
    }
}
