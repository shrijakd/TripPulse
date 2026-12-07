package com.trippulse.orchestrator.domain;

import com.trippulse.domain.booking.ItemType;

import java.util.List;
import java.util.Objects;

/**
 * What the saga will do, and has done so far, for one affected item. Immutable: every step
 * replaces it with an updated copy, and the whole plan is stored with the saga after each step.
 *
 * @param candidates        offers to try, best first (a sold-out first choice falls back to the next)
 * @param chosen            the offer that was held, once a hold succeeds
 * @param originalCancelled the original reservation has been cancelled with its supplier. Past this
 *                          point the change cannot be rolled back automatically.
 */
public record PlannedChange(ItemSnapshot original, ChangeAction action, List<Candidate> candidates, Candidate chosen,
                            String holdId, HoldState holdState, String confirmationReference,
                            boolean originalCancelled, String note) {

    public PlannedChange {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(action, "action");
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
        holdState = holdState == null ? HoldState.NONE : holdState;
        note = note == null ? "" : note;
    }

    public static PlannedChange unchanged(ItemSnapshot original, String note) {
        return new PlannedChange(original, ChangeAction.UNCHANGED, List.of(), null, null, HoldState.NONE, null, false, note);
    }

    public static PlannedChange cancelled(ItemSnapshot original, String note) {
        return new PlannedChange(original, ChangeAction.CANCELLED, List.of(), null, null, HoldState.NONE, null, false, note);
    }

    /** Planned move; the action follows the preferred candidate (same supplier: rescheduled). */
    public static PlannedChange move(ItemSnapshot original, List<Candidate> candidates, String note) {
        if (candidates.isEmpty()) {
            throw new IllegalArgumentException("a move needs at least one candidate");
        }
        return new PlannedChange(original, actionFor(original, candidates.getFirst()), candidates, null, null,
                HoldState.NONE, null, false, note);
    }

    public String itemId() {
        return original.itemId();
    }

    public ItemType itemType() {
        return original.type();
    }

    public PlannedChange held(Candidate candidate, String newHoldId) {
        return new PlannedChange(original, actionFor(original, candidate), candidates, candidate, newHoldId,
                HoldState.HELD, null, originalCancelled, note);
    }

    public PlannedChange confirmed(String reference) {
        return new PlannedChange(original, action, candidates, chosen, holdId, HoldState.CONFIRMED, reference, originalCancelled, note);
    }

    public PlannedChange released() {
        return new PlannedChange(original, action, candidates, chosen, holdId, HoldState.RELEASED, confirmationReference,
                originalCancelled, note);
    }

    public PlannedChange originalWasCancelled() {
        return new PlannedChange(original, action, candidates, chosen, holdId, holdState, confirmationReference, true, note);
    }

    /** The original reservation must be cancelled once the replacement is confirmed (or dropped). */
    public boolean mustCancelOriginal() {
        return action.changesTheTrip() && !originalCancelled && !original.supplierReference().isBlank();
    }

    private static ChangeAction actionFor(ItemSnapshot original, Candidate candidate) {
        return candidate.supplierId().equals(original.supplierId()) ? ChangeAction.RESCHEDULED : ChangeAction.REPLACED;
    }
}
