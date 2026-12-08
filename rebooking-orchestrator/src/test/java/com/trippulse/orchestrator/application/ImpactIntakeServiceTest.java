package com.trippulse.orchestrator.application;

import com.trippulse.orchestrator.MutableClock;
import com.trippulse.orchestrator.application.port.in.AcceptImpactUseCase.Acceptance;
import com.trippulse.orchestrator.application.port.out.ImpactDeduplicator;
import com.trippulse.orchestrator.application.port.out.SagaMetrics;
import com.trippulse.orchestrator.domain.ChangePlanner;
import com.trippulse.orchestrator.domain.Saga;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;

import static com.trippulse.orchestrator.Fixtures.T0;
import static com.trippulse.orchestrator.Fixtures.TOUR;
import static com.trippulse.orchestrator.Fixtures.knockOn;
import static com.trippulse.orchestrator.Fixtures.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

class ImpactIntakeServiceTest {

    final MutableClock clock = new MutableClock(T0);
    final InMemorySagaRepository repository = new InMemorySagaRepository();
    final Set<String> redis = new HashSet<>();
    final List<String> duplicates = new ArrayList<>();
    final ImpactDeduplicator deduplicator = new ImpactDeduplicator() {
        @Override
        public boolean alreadySeen(String impactId) {
            return redis.contains(impactId);
        }

        @Override
        public void remember(String impactId) {
            redis.add(impactId);
        }
    };
    final SagaMetrics metrics = new SagaMetrics() {
        @Override
        public void started() {
        }

        @Override
        public void duplicate(String detectedBy) {
            duplicates.add(detectedBy);
        }

        @Override
        public void step(com.trippulse.orchestrator.domain.SagaStep s, String r, Duration d) {
        }

        @Override
        public void finished(com.trippulse.orchestrator.domain.OutcomeStatus o, Duration l) {
        }

        @Override
        public void retried(com.trippulse.orchestrator.domain.SagaStatus from) {
        }

        @Override
        public void retryFinished(com.trippulse.orchestrator.domain.OutcomeStatus outcome) {
        }

        @Override
        public void lockContended() {
        }
    };
    final SagaDispatcher dispatcher = new SagaDispatcher(repository,
            new SagaExecutor(repository, new FakeSupplierGateway(), new ChangePlanner(Duration.ofHours(24), 3),
                    new OrchestratorSettings(3, 2, Duration.ofMillis(100), Duration.ofSeconds(1), 3, 10), SagaMetrics.NOOP, clock),
            bookingId -> Optional.of(() -> {
            }), SagaMetrics.NOOP, clock, Executors.newVirtualThreadPerTaskExecutor(), 4);
    final ImpactIntakeService intake = new ImpactIntakeService(repository, deduplicator, dispatcher, metrics, clock);

    @AfterEach
    void close() {
        dispatcher.close();
    }

    @Test
    void anImpactStartsOneSagaThatRunsInTheBackground() {
        assertThat(intake.accept(request("imp-1", knockOn(TOUR)))).isEqualTo(Acceptance.ACCEPTED);

        assertThat(redis).contains("imp-1");
        await().atMost(Duration.ofSeconds(5)).until(() -> repository.stored(Saga.idFor("imp-1")).status().isTerminal());
    }

    @Test
    void aReplayIsCaughtByRedisAndWithoutRedisByTheDatabase() {
        intake.accept(request("imp-1", knockOn(TOUR)));

        assertThat(intake.accept(request("imp-1", knockOn(TOUR)))).isEqualTo(Acceptance.DUPLICATE);
        redis.clear();
        assertThat(intake.accept(request("imp-1", knockOn(TOUR)))).isEqualTo(Acceptance.DUPLICATE);

        assertThat(duplicates).containsExactly("redis", "database");
        assertThat(repository.list(null, null, 10)).hasSize(1);
    }

    @Test
    void aFailedInsertIsNeverRememberedAsProcessed() {
        var failing = new InMemorySagaRepository() {
            @Override
            public synchronized boolean create(Saga saga) {
                throw new IllegalStateException("database down");
            }
        };
        var service = new ImpactIntakeService(failing, deduplicator, dispatcher, metrics, clock);

        assertThatThrownBy(() -> service.accept(request("imp-9", knockOn(TOUR)))).hasMessage("database down");
        assertThat(redis).doesNotContain("imp-9");
    }
}
