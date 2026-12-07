package com.trippulse.comms.application;

import com.trippulse.comms.application.port.in.GenerateCommunicationUseCase;
import com.trippulse.comms.application.port.in.LlmStatusQuery;
import com.trippulse.comms.application.port.in.PreviewCommunicationUseCase;
import com.trippulse.comms.application.port.out.CommsMetrics;
import com.trippulse.comms.application.port.out.CommunicationPublisher;
import com.trippulse.comms.application.port.out.CommunicationRepository;
import com.trippulse.comms.application.port.out.DraftUnparseableException;
import com.trippulse.comms.application.port.out.MessageDrafter;
import com.trippulse.comms.domain.CommunicationMessage;
import com.trippulse.comms.domain.CommunicationMessage.AgentSummary;
import com.trippulse.comms.domain.CommunicationMessage.CustomerMessage;
import com.trippulse.comms.domain.Draft;
import com.trippulse.comms.domain.FactSheet;
import com.trippulse.comms.domain.FallbackReason;
import com.trippulse.comms.domain.FallbackTemplates;
import com.trippulse.comms.domain.GenerationMode;
import com.trippulse.comms.domain.Guardrails;
import com.trippulse.comms.domain.MessageIds;
import com.trippulse.comms.domain.OutcomeFacts;
import com.trippulse.comms.domain.OutcomeStatus;
import com.trippulse.comms.domain.RiskFlags;
import com.trippulse.comms.domain.Violation;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * One outcome in, one message out.
 *
 * <ol>
 *   <li><b>Already written?</b> The message log is checked first. A redelivered outcome gets its
 *       stored message published again; the LLM is never paid twice for the same outcome, and the
 *       customer never gets two different wordings.</li>
 *   <li><b>Draft.</b> The LLM is called on a separate thread with a hard time budget, behind a
 *       circuit breaker. Off, open, slow, failing or unparseable all lead to the template.</li>
 *   <li><b>Check.</b> The draft must pass every guardrail; one violation and the template is used
 *       instead, with the violations recorded so the prompt can be improved.</li>
 *   <li><b>Store, then publish.</b> The log row is written first, so if publishing fails the
 *       retry finds the row and republishes the same message.</li>
 * </ol>
 *
 * <p>Risk flags always come from code ({@link RiskFlags}), never from the model.
 */
public class CommunicationService implements GenerateCommunicationUseCase, PreviewCommunicationUseCase, LlmStatusQuery {

    private static final Logger log = LoggerFactory.getLogger(CommunicationService.class);

    private final MessageDrafter drafter;
    private final CommunicationRepository repository;
    private final CommunicationPublisher publisher;
    private final CommsMetrics metrics;
    private final CircuitBreaker breaker;
    private final ExecutorService llmExecutor;
    private final CommsSettings settings;
    private final Clock clock;
    private final Guardrails guardrails = new Guardrails();

    public CommunicationService(MessageDrafter drafter, CommunicationRepository repository,
                                CommunicationPublisher publisher, CommsMetrics metrics, CircuitBreaker breaker,
                                ExecutorService llmExecutor, CommsSettings settings, Clock clock) {
        this.drafter = drafter;
        this.repository = repository;
        this.publisher = publisher;
        this.metrics = metrics;
        this.breaker = breaker;
        this.llmExecutor = llmExecutor;
        this.settings = settings;
        this.clock = clock;
    }

    @Override
    public Optional<CommunicationMessage> handle(OutcomeFacts facts) {
        if (facts.status() == OutcomeStatus.NO_ACTION_NEEDED && settings.skipNoActionNeeded()) {
            metrics.skipped("no_action_needed");
            return Optional.empty();
        }
        Optional<CommunicationMessage> existing = repository.findByOutcomeId(facts.outcomeId());
        if (existing.isPresent()) {
            metrics.duplicateOutcome();
            publisher.publish(existing.get());
            return existing;
        }

        CommunicationRepository.Saved saved = repository.saveIfAbsent(write(facts));
        if (saved.inserted()) {
            metrics.generated(saved.message());
        } else {
            metrics.duplicateOutcome(); // another instance won the race: send its message, not ours
        }
        publisher.publish(saved.message());
        return Optional.of(saved.message());
    }

    @Override
    public Preview preview(OutcomeFacts facts) {
        return new Preview(FactSheet.of(facts).render(), write(facts));
    }

    @Override
    public LlmStatus llmStatus() {
        return new LlmStatus(drafter.describe(), drafter.enabled(), breaker.getState().name(),
                breaker.getMetrics().getFailureRate(), settings.llmTimeout().toMillis());
    }

    /** Writes the message without storing or publishing it. */
    CommunicationMessage write(OutcomeFacts facts) {
        FactSheet sheet = FactSheet.of(facts);
        Attempt attempt = callLlm(sheet);

        if (attempt.drafted() != null) {
            List<Violation> violations = guardrails.check(attempt.drafted().draft(), sheet);
            if (violations.isEmpty()) {
                return message(facts, attempt.drafted().draft(), GenerationMode.LLM, null,
                        attempt.drafted().model(), List.of(), attempt.latency());
            }
            violations.forEach(v -> metrics.guardrailViolation(v.rule()));
            log.info("LLM draft for outcome {} rejected by guardrails: {}", facts.outcomeId(), violations);
            return template(sheet, FallbackReason.GUARDRAIL_VIOLATION, attempt.drafted().model(),
                    violations.stream().map(Violation::toString).toList(), attempt.latency());
        }
        return template(sheet, attempt.reason(), attempt.model(), List.of(), attempt.latency());
    }

    private CommunicationMessage template(FactSheet sheet, FallbackReason reason, String model,
                                          List<String> violations, Duration latency) {
        return message(sheet.facts(), FallbackTemplates.render(sheet), GenerationMode.FALLBACK_TEMPLATE, reason,
                model, violations, latency);
    }

    private CommunicationMessage message(OutcomeFacts facts, Draft draft, GenerationMode mode, FallbackReason reason,
                                         String model, List<String> violations, Duration latency) {
        String language = mode == GenerationMode.LLM ? facts.customer().language()
                : FallbackTemplates.languageFor(facts.customer());
        return new CommunicationMessage(
                MessageIds.forOutcome(facts.outcomeId()),
                facts.outcomeId(),
                facts.sagaId(),
                facts.bookingId(),
                facts.status(),
                new CustomerMessage(settings.channel(), language, draft.customerSubject(), draft.customerBody()),
                new AgentSummary(draft.agentHeadline(), draft.agentSummary(), draft.recommendedActions(),
                        RiskFlags.of(facts)),
                mode,
                reason,
                model,
                violations,
                latency == null ? null : latency.toMillis(),
                clock.instant());
    }

    private Attempt callLlm(FactSheet sheet) {
        if (!drafter.enabled()) {
            return Attempt.failed(FallbackReason.LLM_DISABLED, null, null);
        }
        if (!breaker.tryAcquirePermission()) {
            return Attempt.failed(FallbackReason.CIRCUIT_OPEN, null, null);
        }
        long start = System.nanoTime();
        Future<MessageDrafter.Drafted> call = llmExecutor.submit(() -> drafter.draft(sheet));
        try {
            MessageDrafter.Drafted drafted = call.get(settings.llmTimeout().toMillis(), TimeUnit.MILLISECONDS);
            Duration took = since(start);
            breaker.onSuccess(took.toNanos(), TimeUnit.NANOSECONDS);
            metrics.llmCall("success", took);
            return new Attempt(drafted, null, drafted.model(), took);
        } catch (TimeoutException e) {
            call.cancel(true);
            Duration took = since(start);
            breaker.onError(took.toNanos(), TimeUnit.NANOSECONDS, e);
            metrics.llmCall("timeout", took);
            log.warn("LLM did not answer within {} for outcome {}", settings.llmTimeout(), sheet.facts().outcomeId());
            return Attempt.failed(FallbackReason.TIMEOUT, null, took);
        } catch (ExecutionException e) {
            Duration took = since(start);
            if (e.getCause() instanceof DraftUnparseableException unparseable) {
                // The provider is up and answered; a bad answer is a prompt problem, not an outage.
                breaker.onSuccess(took.toNanos(), TimeUnit.NANOSECONDS);
                metrics.llmCall("unparseable", took);
                log.info("LLM output for outcome {} was not usable: {}", sheet.facts().outcomeId(), unparseable.getMessage());
                return Attempt.failed(FallbackReason.UNPARSEABLE_OUTPUT, unparseable.model(), took);
            }
            breaker.onError(took.toNanos(), TimeUnit.NANOSECONDS, e.getCause());
            metrics.llmCall("error", took);
            log.warn("LLM call failed for outcome {}: {}", sheet.facts().outcomeId(), e.getCause().toString());
            return Attempt.failed(FallbackReason.LLM_ERROR, null, took);
        } catch (InterruptedException e) {
            // Shutting down: give the permission back and let the record be redelivered.
            call.cancel(true);
            breaker.releasePermission();
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for the LLM", e);
        }
    }

    private static Duration since(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos);
    }

    private record Attempt(MessageDrafter.Drafted drafted, FallbackReason reason, String model, Duration latency) {

        static Attempt failed(FallbackReason reason, String model, Duration latency) {
            return new Attempt(null, reason, model, latency);
        }
    }
}
