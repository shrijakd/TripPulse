package com.trippulse.orchestrator.domain;

import com.trippulse.domain.shared.TimeWindow;

import java.util.Objects;

/** One alternative offered by a supplier, remembered so a sold-out first choice can fall back. */
public record Candidate(String offerId, String supplierId, String name, TimeWindow window) {

    public Candidate {
        Objects.requireNonNull(offerId, "offerId");
        Objects.requireNonNull(supplierId, "supplierId");
        Objects.requireNonNull(window, "window");
        name = name == null ? supplierId : name;
    }
}
