package com.trippulse.orchestrator.domain;

/** A command that the saga's current state does not allow, e.g. approving a running saga. */
public class IllegalSagaTransitionException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    public IllegalSagaTransitionException(String message) {
        super(message);
    }
}
