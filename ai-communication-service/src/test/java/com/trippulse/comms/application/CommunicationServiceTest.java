package com.trippulse.comms.application;

import com.trippulse.comms.TestFacts;
import com.trippulse.comms.application.port.out.CommsMetrics;
import com.trippulse.comms.application.port.out.DraftUnparseableException;
import com.trippulse.comms.application.port.out.MessageDrafter.Drafted;
import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.comms.domain.Draft;
import com.trippulse.comms.domain.FallbackReason;
import com.trippulse.comms.domain.GenerationMode;
import com.trippulse.comms.domain.MessageIds;
import com.trippulse.comms.domain.OutcomeFacts;
import com.trippulse.comms.domain.OutcomeStatus;
import com.trippulse.comms.domain.RiskFlags;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CommunicationServiceTest {

    static final Drafted GOOD = new Drafted(TestFacts.goodRebookedDraft(), "scripted/test-model-v1");

    final InMemoryCommunicationRepository repository = new InMemoryCommunicationRepository();
    final List<CommunicationMessage> published = new CopyOnWriteArrayList<>();
    final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    final Clock clock = Clock.fixed(TestFacts.T0.plusSeconds(5), ZoneOffset.UTC);
    final CircuitBreaker breaker = CircuitBreaker.of("llm", CircuitBreakerConfig.custom()
            .slidingWindowSize(4).minimumNumberOfCalls(4).failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofMinutes(1)).build());

    @AfterEach
    void stop() {
        executor.shutdownNow();
    }

    CommunicationService service(ScriptedDrafter drafter) {
        return new CommunicationService(drafter, repository, published::add, CommsMetrics.NOOP, breaker, executor,
                new CommsSettings(Duration.ofMillis(300), "EMAIL", true), clock);
    }

    @Test
    void aFaithfulLlmDraftIsSentAsWritten() {
        CommunicationMessage m = service(new ScriptedDrafter(s -> GOOD)).handle(TestFacts.outcome(OutcomeStatus.REBOOKED)).orElseThrow();

        assertThat(m.generationMode()).isEqualTo(GenerationMode.LLM);
        assertThat(m.fallbackReason()).isNull();
        assertThat(m.model()).isEqualTo("scripted/test-model-v1");
        assertThat(m.customerMessage().body()).isEqualTo(GOOD.draft().customerBody());
        assertThat(m.customerMessage().language()).isEqualTo("en");
        assertThat(m.messageId()).isEqualTo(MessageIds.forOutcome("out-rebooked"));
        assertThat(m.agentSummary().riskFlags()).containsExactly(RiskFlags.NEW_TIME_DIFFERS);
        assertThat(m.llmLatencyMs()).isNotNull();
        assertThat(published).containsExactly(m);
        assertThat(repository.findByOutcomeId("out-rebooked")).contains(m);
    }

    @Test
    void aDraftThatBreaksAGuardrailIsReplacedByTheTemplateAndTheViolationIsKept() {
        Draft good = GOOD.draft();
        Draft withVoucher = new Draft(good.customerSubject(), good.customerBody() + "\nEnjoy a €50 voucher on us.",
                good.agentHeadline(), good.agentSummary(), good.recommendedActions());

        CommunicationMessage m = service(new ScriptedDrafter(s -> new Drafted(withVoucher, "scripted/test-model-v1")))
                .handle(TestFacts.outcome(OutcomeStatus.REBOOKED)).orElseThrow();

        assertThat(m.generationMode()).isEqualTo(GenerationMode.FALLBACK_TEMPLATE);
        assertThat(m.fallbackReason()).isEqualTo(FallbackReason.GUARDRAIL_VIOLATION);
        assertThat(m.model()).isEqualTo("scripted/test-model-v1");
        assertThat(m.guardrailViolations())
                .contains("MONEY_OR_COMPENSATION customerBody: €", "NUMBER_NOT_IN_FACTS customerBody: 50");
        assertThat(m.customerMessage().body()).doesNotContain("voucher").contains("Hotel Bellavista");
    }

    @Test
    void aSlowLlmIsCutOffAtTheBudgetAndTheTemplateIsSent() {
        ScriptedDrafter hangs = new ScriptedDrafter(s -> {
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return GOOD;
        });
        long start = System.nanoTime();

        CommunicationMessage m = service(hangs).handle(TestFacts.outcome(OutcomeStatus.REBOOKED)).orElseThrow();

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        assertThat(m.fallbackReason()).isEqualTo(FallbackReason.TIMEOUT);
        assertThat(m.generationMode()).isEqualTo(GenerationMode.FALLBACK_TEMPLATE);
    }

    @Test
    void aProviderErrorFallsBackToTheTemplate() {
        CommunicationMessage m = service(new ScriptedDrafter(s -> {
            throw new IllegalStateException("HTTP 529 overloaded");
        })).handle(TestFacts.outcome(OutcomeStatus.ROLLED_BACK, "es")).orElseThrow();

        assertThat(m.fallbackReason()).isEqualTo(FallbackReason.LLM_ERROR);
        assertThat(m.customerMessage().language()).isEqualTo("es");
        assertThat(m.customerMessage().body()).startsWith("Estimado/a Giulia:");
        assertThat(m.model()).isNull();
    }

    @Test
    void unparseableOutputFallsBackButDoesNotCountAsAnOutage() {
        ScriptedDrafter garbled = new ScriptedDrafter(s -> {
            throw new DraftUnparseableException("not JSON", "scripted/test-model-v1", null);
        });
        CommunicationService service = service(garbled);

        for (int i = 0; i < 6; i++) {
            CommunicationMessage m = service.handle(TestFacts.outcome("out-" + i, OutcomeStatus.REJECTED, "en")).orElseThrow();
            assertThat(m.fallbackReason()).isEqualTo(FallbackReason.UNPARSEABLE_OUTPUT);
            assertThat(m.model()).isEqualTo("scripted/test-model-v1");
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(garbled.calls).hasValue(6);
    }

    @Test
    void afterRepeatedFailuresTheBreakerOpensAndTheLlmIsNotCalledAtAll() {
        ScriptedDrafter failing = new ScriptedDrafter(s -> {
            throw new IllegalStateException("connection refused");
        });
        CommunicationService service = service(failing);

        for (int i = 0; i < 4; i++) {
            service.handle(TestFacts.outcome("out-" + i, OutcomeStatus.REBOOKED, "en"));
        }
        CommunicationMessage m = service.handle(TestFacts.outcome("out-9", OutcomeStatus.REBOOKED, "en")).orElseThrow();

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(failing.calls).hasValue(4);
        assertThat(m.fallbackReason()).isEqualTo(FallbackReason.CIRCUIT_OPEN);
        assertThat(service.llmStatus().breakerState()).isEqualTo("OPEN");
    }

    @Test
    void withNoProviderEveryMessageIsATemplate() {
        CommunicationMessage m = service(ScriptedDrafter.disabled()).handle(TestFacts.outcome(OutcomeStatus.MANUAL_REVIEW, "de"))
                .orElseThrow();

        assertThat(m.fallbackReason()).isEqualTo(FallbackReason.LLM_DISABLED);
        assertThat(m.llmLatencyMs()).isNull();
        assertThat(m.customerMessage().subject()).isEqualTo("Wir prüfen Ihre Reise BK-20419");
        assertThat(m.agentSummary().riskFlags())
                .containsExactly(RiskFlags.TRIP_STILL_AFFECTED, RiskFlags.ORIGINAL_RESERVATIONS_UNCERTAIN);
    }

    @Test
    void aRedeliveredOutcomeRepublishesTheStoredMessageWithoutCallingTheLlmAgain() {
        ScriptedDrafter drafter = new ScriptedDrafter(s -> GOOD);
        CommunicationService service = service(drafter);
        OutcomeFacts outcome = TestFacts.outcome(OutcomeStatus.REBOOKED);

        CommunicationMessage first = service.handle(outcome).orElseThrow();
        drafter.answer(s -> {
            throw new AssertionError("the LLM must not be called for a duplicate");
        });
        CommunicationMessage second = service.handle(outcome).orElseThrow();

        assertThat(second).isEqualTo(first);
        assertThat(drafter.calls).hasValue(1);
        assertThat(published).containsExactly(first, first);
    }

    @Test
    void whenAnotherInstanceWinsTheRaceItsMessageIsTheOneSent() {
        OutcomeFacts outcome = TestFacts.outcome(OutcomeStatus.REBOOKED);
        CommunicationMessage theirs = service(ScriptedDrafter.disabled()).write(outcome);
        InMemoryCommunicationRepository racing = new InMemoryCommunicationRepository() {
            @Override
            public java.util.Optional<CommunicationMessage> findByOutcomeId(String outcomeId) {
                return java.util.Optional.empty(); // both instances looked before either saved
            }
        };
        racing.byOutcome.put(outcome.outcomeId(), theirs);
        CommunicationService ours = new CommunicationService(new ScriptedDrafter(s -> GOOD), racing, published::add,
                CommsMetrics.NOOP, breaker, executor, new CommsSettings(Duration.ofSeconds(1), "EMAIL", true), clock);

        CommunicationMessage sent = ours.handle(outcome).orElseThrow();

        assertThat(sent).isEqualTo(theirs);
        assertThat(published).containsExactly(theirs);
    }

    @Test
    void anUnaffectedBookingGetsNoMessage() {
        ScriptedDrafter drafter = new ScriptedDrafter(s -> GOOD);

        assertThat(service(drafter).handle(TestFacts.outcome(OutcomeStatus.NO_ACTION_NEEDED))).isEmpty();
        assertThat(drafter.calls).hasValue(0);
        assertThat(published).isEmpty();
    }

    @Test
    void ifPublishingFailsTheMessageIsAlreadyStoredSoTheRetrySendsTheSameOne() {
        ScriptedDrafter drafter = new ScriptedDrafter(s -> GOOD);
        OutcomeFacts outcome = TestFacts.outcome(OutcomeStatus.REBOOKED);
        CommunicationService broken = new CommunicationService(drafter, repository, m -> {
            throw new IllegalStateException("broker down");
        }, CommsMetrics.NOOP, breaker, executor, new CommsSettings(Duration.ofSeconds(1), "EMAIL", true), clock);

        assertThatThrownBy(() -> broken.handle(outcome)).hasMessage("broker down");
        CommunicationMessage retried = service(drafter).handle(outcome).orElseThrow();

        assertThat(drafter.calls).hasValue(1);
        assertThat(published).containsExactly(retried);
    }

    @Test
    void previewWritesButNeitherStoresNorPublishes() {
        var preview = service(new ScriptedDrafter(s -> GOOD)).preview(TestFacts.outcome(OutcomeStatus.REBOOKED));

        assertThat(preview.message().generationMode()).isEqualTo(GenerationMode.LLM);
        assertThat(preview.factSheet()).contains("CUSTOMER FACTS", "AGENT-ONLY FACTS");
        assertThat(repository.byOutcome).isEmpty();
        assertThat(published).isEmpty();
    }
}
