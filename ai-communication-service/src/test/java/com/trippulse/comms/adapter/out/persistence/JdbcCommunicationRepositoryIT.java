package com.trippulse.comms.adapter.out.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.trippulse.comms.TestFacts;
import com.trippulse.comms.application.port.out.CommunicationRepository.Saved;
import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.comms.domain.FallbackReason;
import com.trippulse.comms.domain.GenerationMode;
import com.trippulse.comms.domain.MessageIds;
import com.trippulse.comms.domain.OutcomeStatus;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class JdbcCommunicationRepositoryIT {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("trippulse_comms").withUsername("trippulse_comms").withPassword("trippulse");

    static JdbcClient jdbc;
    static JdbcCommunicationRepository repository;

    @BeforeAll
    static void migrate() {
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setUrl(POSTGRES.getJdbcUrl());
        ds.setUser(POSTGRES.getUsername());
        ds.setPassword(POSTGRES.getPassword());
        Flyway.configure().dataSource(ds).load().migrate();
        jdbc = JdbcClient.create(ds);
        repository = new JdbcCommunicationRepository(jdbc, new ObjectMapper());
    }

    @BeforeEach
    void clean() {
        jdbc.sql("DELETE FROM communication").update();
    }

    static CommunicationMessage message(String outcomeId, GenerationMode mode, FallbackReason reason, List<String> violations) {
        return new CommunicationMessage(MessageIds.forOutcome(outcomeId), outcomeId, "saga-1", TestFacts.BOOKING,
                OutcomeStatus.ROLLED_BACK,
                new CommunicationMessage.CustomerMessage("EMAIL", "it", "Aggiornamento", "Gentile Giulia, …\n\nCordiali saluti"),
                new CommunicationMessage.AgentSummary("ROLLED_BACK", "Failed at HOLD_TOUR.",
                        List.of("Call the customer."), List.of("TRIP_STILL_AFFECTED")),
                mode, reason, mode == GenerationMode.LLM ? "anthropic/claude-opus-5-5" : null, violations,
                mode == GenerationMode.LLM ? 1830L : null, TestFacts.T0);
    }

    @Test
    void storesAndReadsBackEveryField() {
        CommunicationMessage m = message("out-1", GenerationMode.FALLBACK_TEMPLATE, FallbackReason.GUARDRAIL_VIOLATION,
                List.of("MONEY_OR_COMPENSATION customerBody: €"));

        assertThat(repository.saveIfAbsent(m)).isEqualTo(new Saved(m, true));
        assertThat(repository.findByOutcomeId("out-1")).contains(m);
        assertThat(repository.findById(m.messageId())).contains(m);
    }

    @Test
    void theFirstMessageForAnOutcomeWinsAndTheSecondGetsItBack() {
        CommunicationMessage first = message("out-1", GenerationMode.LLM, null, List.of());
        CommunicationMessage second = message("out-1", GenerationMode.FALLBACK_TEMPLATE, FallbackReason.TIMEOUT, List.of());

        repository.saveIfAbsent(first);
        Saved saved = repository.saveIfAbsent(second);

        assertThat(saved.inserted()).isFalse();
        assertThat(saved.message()).isEqualTo(first);
        assertThat(jdbc.sql("SELECT count(*) FROM communication").query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void filtersByBookingAndModeAndCountsForTheStatsEndpoint() {
        repository.saveIfAbsent(message("out-1", GenerationMode.LLM, null, List.of()));
        repository.saveIfAbsent(message("out-2", GenerationMode.FALLBACK_TEMPLATE, FallbackReason.GUARDRAIL_VIOLATION,
                List.of("NUMBER_NOT_IN_FACTS customerBody: 49", "MONEY_OR_COMPENSATION customerBody: €")));
        repository.saveIfAbsent(message("out-3", GenerationMode.FALLBACK_TEMPLATE, FallbackReason.TIMEOUT, List.of()));

        assertThat(repository.find(TestFacts.BOOKING, GenerationMode.FALLBACK_TEMPLATE, 10)).hasSize(2);
        assertThat(repository.find(null, GenerationMode.LLM, 10)).singleElement()
                .extracting(CommunicationMessage::outcomeId).isEqualTo("out-1");
        assertThat(repository.find("BK-other", null, 10)).isEmpty();
        assertThat(repository.find(null, null, 2)).hasSize(2);

        var stats = repository.stats();
        assertThat(stats.get("byMode")).containsEntry("FALLBACK_TEMPLATE", 2L).containsEntry("LLM", 1L);
        assertThat(stats.get("byFallbackReason")).containsEntry("GUARDRAIL_VIOLATION", 1L).containsEntry("TIMEOUT", 1L);
        assertThat(stats.get("byGuardrailRule"))
                .containsEntry("NUMBER_NOT_IN_FACTS", 1L).containsEntry("MONEY_OR_COMPENSATION", 1L);
    }
}
