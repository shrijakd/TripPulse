package com.trippulse.orchestrator.application.port.out;

import com.trippulse.orchestrator.domain.OutcomeStatus;
import com.trippulse.orchestrator.domain.SagaStatus;
import com.trippulse.orchestrator.domain.SagaStep;

import java.time.Duration;

/** What the orchestrator reports about its sagas. */
public interface SagaMetrics {

    void started();

    /** @param detectedBy redis or database */
    void duplicate(String detectedBy);

    /** @param result ok, retry, failed */
    void step(SagaStep step, String result, Duration duration);

    /**
     * An original saga (round 0) finished.
     *
     * @param decisionLatency from disruption ingestion to the saga's outcome: the end-to-end SLO
     */
    void finished(OutcomeStatus outcome, Duration decisionLatency);

    /** A person asked to run a finished saga again. */
    void retried(SagaStatus from);

    /** A retried saga finished. Kept out of the SLO timer: its clock started when a person clicked. */
    void retryFinished(OutcomeStatus outcome);

    void lockContended();

    SagaMetrics NOOP = new SagaMetrics() {
        @Override
        public void started() {
        }

        @Override
        public void duplicate(String detectedBy) {
        }

        @Override
        public void step(SagaStep step, String result, Duration duration) {
        }

        @Override
        public void finished(OutcomeStatus outcome, Duration decisionLatency) {
        }

        @Override
        public void retried(SagaStatus from) {
        }

        @Override
        public void retryFinished(OutcomeStatus outcome) {
        }

        @Override
        public void lockContended() {
        }
    };
}
