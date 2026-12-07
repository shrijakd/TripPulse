package com.trippulse.ingestion.domain.normalize;

import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.shared.Preconditions;

/** A disruption in the shared domain vocabulary, plus the source facts it came from. */
public record NormalizedDisruption(Disruption disruption, DisruptionDetails details) {

    public NormalizedDisruption {
        Preconditions.requireNonNull(disruption, "disruption");
        Preconditions.requireNonNull(details, "details");
    }
}
