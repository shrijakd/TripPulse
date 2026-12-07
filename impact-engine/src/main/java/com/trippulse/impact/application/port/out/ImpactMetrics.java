package com.trippulse.impact.application.port.out;

import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.impact.SeverityBand;

import java.time.Duration;

/** What the engine reports about itself. Kept out of the processors' logic as a port. */
public interface ImpactMetrics {

    /** One alert and what de-duplication decided (opened, escalated, merged, replayed). */
    void alert(DisruptionType type, String decision);

    /** One ImpactedBooking published. */
    void impact(SeverityBand band);

    /** Time from the alert's ingestion to the end of its assessment. */
    void assessmentLatency(Duration latency);

    /** One booking update and what indexing did with it (indexed, removed, stale, invalid). */
    void booking(String outcome);

    /** One record that could not be processed and was dead-lettered or dropped. */
    void rejected(String topic, String reason);

    ImpactMetrics NOOP = new ImpactMetrics() {
        @Override
        public void alert(DisruptionType type, String decision) {
        }

        @Override
        public void impact(SeverityBand band) {
        }

        @Override
        public void assessmentLatency(Duration latency) {
        }

        @Override
        public void booking(String outcome) {
        }

        @Override
        public void rejected(String topic, String reason) {
        }
    };
}
