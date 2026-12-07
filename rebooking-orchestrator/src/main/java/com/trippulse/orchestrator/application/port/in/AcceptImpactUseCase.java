package com.trippulse.orchestrator.application.port.in;

import com.trippulse.orchestrator.domain.RebookingRequest;

/** An impact arrived from Kafka: start a saga for it, exactly once. */
public interface AcceptImpactUseCase {

    enum Acceptance {
        ACCEPTED,
        DUPLICATE
    }

    Acceptance accept(RebookingRequest request);
}
