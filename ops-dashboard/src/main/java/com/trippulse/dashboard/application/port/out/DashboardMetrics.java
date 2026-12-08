package com.trippulse.dashboard.application.port.out;

/** What the dashboard reports about itself. */
public interface DashboardMetrics {

    /** @param kind disruption, impact, progress, outcome, message */
    void eventApplied(String kind, boolean changedTheView);

    void deltaPublished(int entities);

    /** @param result ok, rejected, throttled */
    void login(String result);

    /** @param action approve, reject, retry; @param status the orchestrator's HTTP status */
    void override(String action, int status);

    DashboardMetrics NOOP = new DashboardMetrics() {
        @Override
        public void eventApplied(String kind, boolean changedTheView) {
        }

        @Override
        public void deltaPublished(int entities) {
        }

        @Override
        public void login(String result) {
        }

        @Override
        public void override(String action, int status) {
        }
    };
}
