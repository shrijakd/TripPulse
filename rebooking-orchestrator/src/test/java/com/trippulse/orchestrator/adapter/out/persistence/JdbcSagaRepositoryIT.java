package com.trippulse.orchestrator.adapter.out.persistence;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.shared.TimeWindow;
import com.trippulse.orchestrator.adapter.out.outbox.AvroOutboxEncoder;
import com.trippulse.orchestrator.application.port.out.ConcurrentSagaUpdateException;
import com.trippulse.orchestrator.domain.Candidate;
import com.trippulse.orchestrator.domain.ChangeAction;
import com.trippulse.orchestrator.domain.PlannedChange;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaStatus;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.List;

import static com.trippulse.orchestrator.Fixtures.AVAILABLE;
import static com.trippulse.orchestrator.Fixtures.COACH;
import static com.trippulse.orchestrator.Fixtures.T0;
import static com.trippulse.orchestrator.Fixtures.TOUR;
import static com.trippulse.orchestrator.Fixtures.flightDelayed;
import static com.trippulse.orchestrator.Fixtures.knockOn;
import static com.trippulse.orchestrator.Fixtures.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The SQL, the JSONB round trip, optimistic locking and FIFO queries against real Postgres 16. */
@Testcontainers
class JdbcSagaRepositoryIT {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static JdbcClient jdbc;
    static JdbcSagaRepository repository;

    @BeforeAll
    static void migrate() {
        var ds = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc = JdbcClient.create(ds);
        repository = new JdbcSagaRepository(jdbc, new TransactionTemplate(new DataSourceTransactionManager(ds)), new AvroOutboxEncoder());
    }

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE saga, outbox_event, booking_item").update();
    }

    int outboxRows() {
        return jdbc.sql("SELECT count(*) FROM outbox_event").query(Integer.class).single();
    }

    @Test
    void createsOneSagaPerImpactWithItsStartedEvent() {
        assertThat(repository.create(Saga.start(request("imp-1", knockOn(TOUR)), T0))).isTrue();
        assertThat(repository.create(Saga.start(request("imp-1", knockOn(TOUR)), T0))).isFalse();

        assertThat(outboxRows()).isEqualTo(1);
        Saga stored = repository.find(Saga.idFor("imp-1")).orElseThrow();
        assertThat(stored.version()).isEqualTo(1);
        assertThat(stored.request()).isEqualTo(request("imp-1", knockOn(TOUR)));
    }

    @Test
    void planAndDecisionSurviveTheJsonRoundTrip() {
        Saga saga = Saga.start(request("imp-1", flightDelayed(), knockOn(TOUR)), T0);
        repository.create(saga);
        Candidate offer = new Candidate("OFR-1", "TOUR-OTHER", "Other", new TimeWindow(AVAILABLE, AVAILABLE.plus(Duration.ofHours(3))));
        saga.beginAttempt(T0);
        saga.planned(List.of(PlannedChange.cancelled(TOUR, "none")), 3, T0);
        saga.approve("agent-7", "ok", T0);
        saga.update(PlannedChange.move(TOUR, List.of(offer), "n").held(offer, "HLD-1"), T0);
        repository.save(saga);

        Saga loaded = repository.find(saga.id()).orElseThrow();

        assertThat(loaded.plan()).isEqualTo(saga.plan());
        assertThat(loaded.decision()).isEqualTo(saga.decision());
        assertThat(loaded.status()).isEqualTo(SagaStatus.RUNNING);
        assertThat(loaded.version()).isEqualTo(2);
        assertThat(loaded.progressSequence()).isEqualTo(saga.progressSequence());
    }

    @Test
    void aRetryIsStoredWithItsLineageAndOnlyOncePerRound() {
        Saga original = Saga.start(request("imp-1", knockOn(TOUR)), T0);
        repository.create(original);
        Saga rejected = repository.find(original.id()).orElseThrow();
        rejected.beginAttempt(T0);
        rejected.planned(List.of(PlannedChange.cancelled(TOUR, "none")), 3, T0);
        rejected.reject("agent-1", "keep the original", T0);
        repository.save(rejected);

        Saga retry = Saga.retry(repository.find(original.id()).orElseThrow(), "agent-7", "try again", T0.plusSeconds(60));
        assertThat(repository.create(retry)).isTrue();
        assertThat(repository.create(Saga.retry(repository.find(original.id()).orElseThrow(), "agent-8", null, T0)))
                .as("a second retry of the same saga").isFalse();
        assertThat(repository.create(Saga.start(request("imp-1", knockOn(TOUR)), T0)))
                .as("a replayed impact still maps to round 0").isFalse();

        Saga loaded = repository.find(retry.id()).orElseThrow();
        assertThat(loaded.round()).isEqualTo(1);
        assertThat(loaded.retry()).isEqualTo(retry.retry());
        assertThat(repository.find(original.id()).orElseThrow().retry()).isEmpty();
        assertThat(repository.headOf(loaded.bookingId())).hasValueSatisfying(h -> assertThat(h.id()).isEqualTo(retry.id()));
        assertThat(repository.list(null, loaded.bookingId(), 10)).extracting(Saga::round).containsExactly(1, 0);
    }

    @Test
    void aStaleCopyCannotOverwriteANewerSave() {
        repository.create(Saga.start(request("imp-1", knockOn(TOUR)), T0));
        Saga first = repository.find(Saga.idFor("imp-1")).orElseThrow();
        Saga stale = repository.find(Saga.idFor("imp-1")).orElseThrow();
        first.beginAttempt(T0);
        repository.save(first);
        stale.beginAttempt(T0);
        stale.stepFailed("x", true, T0.plusSeconds(1), 3, T0);

        assertThatThrownBy(() -> repository.save(stale)).isInstanceOf(ConcurrentSagaUpdateException.class);
        assertThat(outboxRows()).isEqualTo(1);
    }

    @Test
    void headAndDueFollowArrivalOrderAndSkipBookingsWaitingForAHuman() {
        repository.create(Saga.start(request("imp-1", "BK-1", knockOn(TOUR)), T0));
        repository.create(Saga.start(request("imp-2", "BK-1", knockOn(COACH)), T0));
        repository.create(Saga.start(request("imp-3", "BK-2", knockOn(TOUR)), T0));

        assertThat(repository.headOf("BK-1").orElseThrow().impactId()).isEqualTo("imp-1");
        assertThat(repository.bookingsDue(T0, 10)).containsExactlyInAnyOrder("BK-1", "BK-2");

        Saga head = repository.headOf("BK-1").orElseThrow();
        head.beginAttempt(T0);
        head.planned(List.of(PlannedChange.cancelled(TOUR, "none")), 3, T0);
        repository.save(head);

        assertThat(repository.headOf("BK-1").orElseThrow().impactId()).isEqualTo("imp-1");
        assertThat(repository.bookingsDue(T0, 10)).containsExactly("BK-2");
        assertThat(repository.list(SagaStatus.AWAITING_APPROVAL, null, 10)).hasSize(1);
        assertThat(repository.list(null, "BK-1", 10)).extracting(Saga::impactId).containsExactly("imp-2", "imp-1");
    }

    @Test
    void aRebookedSagaRecordsTheBookingsCurrentItems() {
        Saga saga = Saga.start(request("imp-1", knockOn(TOUR), knockOn(COACH)), T0);
        repository.create(saga);
        Candidate offer = new Candidate("OFR-1", "TOUR-OTHER", "Other tour", new TimeWindow(AVAILABLE, AVAILABLE.plus(Duration.ofHours(3))));
        saga.beginAttempt(T0);
        saga.planned(List.of(PlannedChange.move(TOUR, List.of(offer), ""), PlannedChange.cancelled(COACH, "none")), 3, T0);
        saga.approve("agent", "", T0);
        saga.update(saga.plan().getFirst().held(offer, "HLD-1").confirmed("CNF-T-1").originalWasCancelled(), T0);
        for (int i = 0; i < 5; i++) {
            saga.beginAttempt(T0);
            saga.stepSucceeded("ok", T0);
        }
        repository.save(saga);

        var items = repository.currentItems("BK-1");

        assertThat(items.get("T1").item().supplierId()).isEqualTo("TOUR-OTHER");
        assertThat(items.get("T1").item().supplierReference()).isEqualTo("CNF-T-1");
        assertThat(items.get("T1").item().type()).isEqualTo(ItemType.TOUR);
        assertThat(items.get("T1").cancelled()).isFalse();
        assertThat(items.get("C1").cancelled()).isTrue();
        assertThat(saga.plan().get(1).action()).isEqualTo(ChangeAction.CANCELLED);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event WHERE topic = 'rebooking.outcomes'").query(Integer.class).single()).isEqualTo(1);
    }
}
