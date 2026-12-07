package com.trippulse.ingestion.simulator;

import com.trippulse.ingestion.application.IngestionResult;

import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Live progress of one scenario run. Thread-safe: emissions complete on scheduler threads. */
public final class ScenarioRun {

    public enum Status { RUNNING, COMPLETED, COMPLETED_WITH_ERRORS }

    /** Immutable snapshot for the API. */
    public record View(String runId, String scenario, double speed, Instant anchor, Instant startedAt,
                       int planned, Map<IngestionResult.Outcome, Integer> outcomes, int failed, String lastError,
                       Status status) {
    }

    private final String runId;
    private final String scenario;
    private final double speed;
    private final Instant anchor;
    private final Instant startedAt;
    private final int planned;
    private final Map<IngestionResult.Outcome, AtomicInteger> outcomes = new EnumMap<>(IngestionResult.Outcome.class);
    private final AtomicInteger failed = new AtomicInteger();
    private volatile String lastError;

    public ScenarioRun(String runId, String scenario, double speed, Instant anchor, Instant startedAt, int planned) {
        this.runId = runId;
        this.scenario = scenario;
        this.speed = speed;
        this.anchor = anchor;
        this.startedAt = startedAt;
        this.planned = planned;
        for (IngestionResult.Outcome o : IngestionResult.Outcome.values()) {
            outcomes.put(o, new AtomicInteger());
        }
    }

    public String runId() {
        return runId;
    }

    void recordOutcome(IngestionResult.Outcome outcome) {
        outcomes.get(outcome).incrementAndGet();
    }

    void recordFailure(Exception e) {
        lastError = e.getClass().getSimpleName() + ": " + e.getMessage();
        failed.incrementAndGet();
    }

    public View view() {
        Map<IngestionResult.Outcome, Integer> counts = new EnumMap<>(IngestionResult.Outcome.class);
        outcomes.forEach((k, v) -> counts.put(k, v.get()));
        int done = counts.values().stream().mapToInt(Integer::intValue).sum() + failed.get();
        Status status = done < planned ? Status.RUNNING
                : failed.get() == 0 ? Status.COMPLETED : Status.COMPLETED_WITH_ERRORS;
        return new View(runId, scenario, speed, anchor, startedAt, planned, Map.copyOf(counts), failed.get(),
                lastError, status);
    }
}
