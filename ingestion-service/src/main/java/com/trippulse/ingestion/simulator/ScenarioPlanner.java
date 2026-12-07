package com.trippulse.ingestion.simulator;

import com.trippulse.domain.shared.Preconditions;
import com.trippulse.ingestion.domain.feed.FeedMessage;
import com.trippulse.ingestion.domain.feed.FlightStatusUpdate;
import com.trippulse.ingestion.domain.feed.SupplierStatusUpdate;
import com.trippulse.ingestion.domain.feed.WeatherAlert;
import com.trippulse.ingestion.simulator.ScenarioDefinition.Step;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Turns a scenario definition into a timed list of concrete feed messages. Pure and deterministic,
 * so plans are unit-testable without schedulers or Kafka.
 */
public final class ScenarioPlanner {

    public static final double MAX_SPEED = 3600;

    /** A feed message and when to emit it, in real time from the run start. */
    public record PlannedEmission(Duration offset, FeedMessage message) {
    }

    /**
     * @param runId  makes every sourceEventId unique per run, so running a scenario twice is not
     *               dropped as a replay
     * @param speed  1 = real time, 60 = one scenario minute per real second
     */
    public List<PlannedEmission> plan(ScenarioDefinition scenario, String runId, Instant anchor, Instant runStart,
                                      double speed) {
        Preconditions.requireNonBlank(runId, "runId");
        Preconditions.require(speed > 0 && speed <= MAX_SPEED, "speed must be in (0, " + MAX_SPEED + "]");

        List<PlannedEmission> plan = new ArrayList<>();
        for (int s = 0; s < scenario.steps().size(); s++) {
            Step step = scenario.steps().get(s);
            for (int r = 0; r < step.repeat().times(); r++) {
                Duration scenarioOffset = step.at().plus(step.repeat().every().multipliedBy(r));
                Duration realOffset = Duration.ofMillis(Math.round(scenarioOffset.toMillis() / speed));
                Instant emittedAt = runStart.plus(realOffset);
                String sourceEventId = "%s-s%d-r%d".formatted(runId, s, r);
                plan.add(new PlannedEmission(realOffset, message(step, sourceEventId, anchor, emittedAt)));
            }
        }
        plan.sort(Comparator.comparing(PlannedEmission::offset));
        return List.copyOf(plan);
    }

    private static FeedMessage message(Step step, String id, Instant anchor, Instant emittedAt) {
        if (step.flight() != null) {
            var f = step.flight();
            DemoCatalog.ScheduledFlight flight = DemoCatalog.flight(f.flightNumber())
                    .orElseThrow(() -> new IllegalArgumentException("flight " + f.flightNumber() + " is not in the demo catalog"));
            Instant scheduled = flight.departure(anchor);
            Instant estimated = f.delay() == null ? null : scheduled.plus(f.delay());
            return new FlightStatusUpdate(id, flight.flightNumber(), flight.origin(), flight.destination(),
                    scheduled, estimated, f.status(), emittedAt);
        }
        if (step.weather() != null) {
            var w = step.weather();
            Instant effective = anchor.plus(w.startsIn());
            return new WeatherAlert(id, w.location(), w.phenomenon(), w.severity(), effective, effective.plus(w.lasts()),
                    w.headline(), w.windSpeedKph(), w.closesAirport(), emittedAt);
        }
        var s = step.supplier();
        Instant closedFrom = anchor.plus(s.closesIn());
        return new SupplierStatusUpdate(id, s.supplierId(), s.supplierType(), SupplierStatusUpdate.Status.CLOSED,
                closedFrom, s.lasts() == null ? null : closedFrom.plus(s.lasts()), s.reason(), emittedAt);
    }
}
