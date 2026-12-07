package com.trippulse.orchestrator.application.port.out;

import java.util.UUID;

/** Someone else saved the saga since it was loaded (optimistic lock). Reload and decide again. */
public class ConcurrentSagaUpdateException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ConcurrentSagaUpdateException(UUID sagaId, long expectedVersion) {
        super("saga " + sagaId + " was modified concurrently (expected version " + expectedVersion + ")");
    }
}
