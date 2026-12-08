package com.trippulse.orchestrator.domain;

/** Whether a finished saga may be run again, judged from how it ended. */
public enum RetryPolicy {

    /**
     * The trip is exactly as before: every hold was released (ROLLED_BACK), or an agent rejected
     * the plan (REJECTED). Running the saga again cannot leave anything half-done.
     */
    SAFE,

    /**
     * The saga ended in manual review: an original may already be cancelled, or a hold may still be
     * open. Only someone who has checked the supplier side should start it again.
     */
    NEEDS_REVIEW,

    /** Still running, waiting for approval, or finished as intended (REBOOKED, NO_ACTION_NEEDED). */
    NOT_RETRYABLE
}
