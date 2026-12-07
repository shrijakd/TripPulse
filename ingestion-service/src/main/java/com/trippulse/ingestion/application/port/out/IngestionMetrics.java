package com.trippulse.ingestion.application.port.out;

import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.ingestion.application.IngestionResult;

/** Outcome counters. A port so the application layer does not depend on a metrics library. */
public interface IngestionMetrics {

    void recordOutcome(DisruptionSource source, IngestionResult.Outcome outcome);

    void recordPublishFailure(DisruptionSource source);

    IngestionMetrics NOOP = new IngestionMetrics() {
        @Override
        public void recordOutcome(DisruptionSource source, IngestionResult.Outcome outcome) {
        }

        @Override
        public void recordPublishFailure(DisruptionSource source) {
        }
    };
}
