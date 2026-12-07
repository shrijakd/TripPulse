package com.trippulse.orchestrator.domain;

import com.trippulse.domain.booking.ItemType;

import java.util.Optional;

/**
 * Forward steps, in execution order. Holds come before confirmation so nothing is committed until
 * every replacement is secured: either the whole trip is rebooked or nothing changes.
 */
public enum SagaStep {
    FIND_ALTERNATIVES(null),
    HOLD_HOTEL(ItemType.HOTEL),
    HOLD_TOUR(ItemType.TOUR),
    REASSIGN_GUIDE(ItemType.GUIDE),
    REASSIGN_COACH(ItemType.COACH),
    CONFIRM_ALL(null);

    private final ItemType holds;

    SagaStep(ItemType holds) {
        this.holds = holds;
    }

    /** The item type a hold step reserves; empty for FIND_ALTERNATIVES and CONFIRM_ALL. */
    public Optional<ItemType> holds() {
        return Optional.ofNullable(holds);
    }

    public Optional<SagaStep> next() {
        int i = ordinal() + 1;
        return i < values().length ? Optional.of(values()[i]) : Optional.empty();
    }
}
