package com.trippulse.comms.application.port.out;

/**
 * The model answered, but not with the JSON that was asked for (or it refused). The provider is
 * healthy, so this does not count against the circuit breaker.
 */
public class DraftUnparseableException extends RuntimeException {

    private final String model;

    public DraftUnparseableException(String message, String model, Throwable cause) {
        super(message, cause);
        this.model = model;
    }

    public String model() {
        return model;
    }
}
