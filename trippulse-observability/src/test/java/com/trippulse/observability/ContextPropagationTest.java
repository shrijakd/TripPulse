package com.trippulse.observability;

import com.trippulse.observability.test.TestTracing;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class ContextPropagationTest {

    private final TestTracing tracing = new TestTracing();
    private final ObservationRegistry observations = ObservationRegistry.create();

    ContextPropagationTest() {
        observations.observationConfig().observationHandler(new DefaultTracingObservationHandler(tracing.tracer()));
    }

    @AfterEach
    void close() {
        tracing.close();
    }

    @Test
    void workOnAnotherThreadJoinsTheTraceOfTheThreadThatSubmittedIt() throws Exception {
        try (ExecutorService threads = ContextPropagation.propagating(Executors.newVirtualThreadPerTaskExecutor())) {
            Observation consume = Observation.start("kafka consume", observations);
            String submitter;
            CompletableFuture<Span> seen = new CompletableFuture<>();
            try (Observation.Scope ignored = consume.openScope()) {
                submitter = tracing.tracer().currentSpan().context().spanId();
                threads.execute(() -> seen.complete(tracing.tracer().currentSpan()));
            } finally {
                consume.stop();
            }

            Span onWorker = seen.get(5, TimeUnit.SECONDS);
            assertThat(onWorker).isNotNull();
            assertThat(onWorker.context().spanId()).isEqualTo(submitter);
        }
    }

    @Test
    void aPlainExecutorLosesTheTrace() throws Exception {
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            Observation consume = Observation.start("kafka consume", observations);
            CompletableFuture<Boolean> hasSpan = new CompletableFuture<>();
            try (Observation.Scope ignored = consume.openScope()) {
                threads.execute(() -> hasSpan.complete(tracing.tracer().currentSpan() != null));
            } finally {
                consume.stop();
            }

            assertThat(hasSpan.get(5, TimeUnit.SECONDS)).isFalse();
        }
    }
}
