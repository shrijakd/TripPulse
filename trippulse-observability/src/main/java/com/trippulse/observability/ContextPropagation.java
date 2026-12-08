package com.trippulse.observability;

import io.micrometer.context.ContextExecutorService;
import io.micrometer.context.ContextSnapshotFactory;

import java.util.concurrent.ExecutorService;

/**
 * Hands the caller's trace context to work it submits to another thread.
 *
 * <p>Sagas run on virtual threads, off the Kafka consumer thread; LLM calls run on their own threads
 * so a timeout can abandon them. Without this the work would start a new, unrelated trace. With it,
 * the supplier calls of a saga, or the model call of a message, show up inside the trace of the
 * Kafka record that caused them.
 */
public final class ContextPropagation {

    private static final ContextSnapshotFactory SNAPSHOTS = ContextSnapshotFactory.builder().build();

    private ContextPropagation() {
    }

    /** Wraps the executor so each task runs with the context of the thread that submitted it. */
    public static ExecutorService propagating(ExecutorService executor) {
        return ContextExecutorService.wrap(executor, SNAPSHOTS::captureAll);
    }
}
