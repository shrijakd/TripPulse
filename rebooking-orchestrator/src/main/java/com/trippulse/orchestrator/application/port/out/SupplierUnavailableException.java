package com.trippulse.orchestrator.application.port.out;

import java.time.Duration;

/** The supplier layer could not answer now (down, circuit open, timeout). Retry later. */
public class SupplierUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final transient Duration retryAfter;

    public SupplierUnavailableException(String message, Duration retryAfter, Throwable cause) {
        super(message, cause);
        this.retryAfter = retryAfter == null ? Duration.ofSeconds(1) : retryAfter;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
