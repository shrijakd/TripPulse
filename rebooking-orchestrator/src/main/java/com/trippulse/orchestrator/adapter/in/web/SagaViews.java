package com.trippulse.orchestrator.adapter.in.web;

import com.trippulse.orchestrator.domain.ApprovalDecision;
import com.trippulse.orchestrator.domain.CurrentItem;
import com.trippulse.orchestrator.domain.ItemSnapshot;
import com.trippulse.orchestrator.domain.PlannedChange;
import com.trippulse.orchestrator.domain.Saga;
import com.trippulse.orchestrator.domain.SagaRetry;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** JSON views of sagas for agents and the dashboard. */
final class SagaViews {

    private SagaViews() {
    }

    record SagaSummary(String sagaId, String impactId, String bookingId, String customer, String disruptionType,
                       String severityBand, String status, String step, int attempt, String outcome, String failedStep,
                       String failureReason, Instant createdAt, Instant updatedAt, Instant completedAt, int round,
                       String retryOf, String retryPolicy) {

        static SagaSummary of(Saga s) {
            return new SagaSummary(s.id().toString(), s.impactId(), s.bookingId(), s.request().customer().displayName(),
                    s.request().disruptionType().name(), s.request().severityBand().name(), s.status().name(),
                    s.step().name(), s.attempt(), s.outcome().map(Enum::name).orElse(null),
                    s.failedStep().map(Enum::name).orElse(null), s.failureReason().orElse(null), s.createdAt(),
                    s.updatedAt(), s.completedAt().orElse(null), s.round(),
                    s.retry().map(r -> r.retryOf().toString()).orElse(null), s.retryPolicy().name());
        }
    }

    record ChangeView(String itemId, String itemType, String action, ItemSnapshot original, int candidates,
                      String newSupplierId, String newName, Instant newStart, Instant newEnd, String holdId,
                      String holdState, String confirmationReference, boolean originalCancelled, String note) {

        static ChangeView of(PlannedChange c) {
            return new ChangeView(c.itemId(), c.itemType().name(), c.action().name(), c.original(), c.candidates().size(),
                    c.chosen() == null ? (c.candidates().isEmpty() ? null : c.candidates().getFirst().supplierId()) : c.chosen().supplierId(),
                    c.chosen() == null ? (c.candidates().isEmpty() ? null : c.candidates().getFirst().name()) : c.chosen().name(),
                    c.chosen() == null ? (c.candidates().isEmpty() ? null : c.candidates().getFirst().window().start()) : c.chosen().window().start(),
                    c.chosen() == null ? (c.candidates().isEmpty() ? null : c.candidates().getFirst().window().end()) : c.chosen().window().end(),
                    c.holdId(), c.holdState().name(), c.confirmationReference(), c.originalCancelled(), c.note());
        }
    }

    record SagaDetail(SagaSummary saga, String disruptionId, String impactKey, int severityScore,
                      Instant disruptionIngestedAt, Instant triggeredAt, List<ChangeView> plan, ApprovalDecision decision, Instant nextAttemptAt,
                      long version, SagaRetry retry) {

        static SagaDetail of(Saga s) {
            return new SagaDetail(SagaSummary.of(s), s.request().disruptionId(), s.request().impactKey(),
                    s.request().severityScore(), s.request().disruptionIngestedAt(), s.request().triggeredAt(),
                    s.plan().stream().map(ChangeView::of).toList(), s.decision().orElse(null),
                    s.nextAttemptAt().orElse(null), s.version(), s.retry().orElse(null));
        }
    }

    record CurrentItemView(ItemSnapshot item, boolean cancelled, String lastSagaId) {

        static CurrentItemView of(CurrentItem c) {
            return new CurrentItemView(c.item(), c.cancelled(), c.lastSagaId());
        }
    }

    /** The decider is the caller (token subject); a decidedBy field in the body is ignored. */
    record ApproveRequest(@Size(max = 500) String note) {
    }

    record RejectRequest(@Size(max = 500) String reason) {
    }

    record RetryRequest(@Size(max = 500) String note) {
    }
}
