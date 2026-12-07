package com.trippulse.ingestion.simulator;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.ingestion.domain.feed.FeedMessage;
import com.trippulse.ingestion.domain.feed.FlightStatusUpdate;
import com.trippulse.ingestion.domain.feed.SupplierStatusUpdate;
import com.trippulse.ingestion.domain.feed.WeatherAlert;
import com.trippulse.ingestion.simulator.ScenarioDefinition.FlightStep;
import com.trippulse.ingestion.simulator.ScenarioDefinition.Repeat;
import com.trippulse.ingestion.simulator.ScenarioDefinition.Step;
import com.trippulse.ingestion.simulator.ScenarioDefinition.SupplierStep;
import com.trippulse.ingestion.simulator.ScenarioDefinition.WeatherStep;
import com.trippulse.ingestion.simulator.ScenarioPlanner.PlannedEmission;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ScenarioPlannerTest {

    private static final Instant ANCHOR = Instant.parse("2026-12-07T08:00:00Z");
    private static final Instant RUN_START = Instant.parse("2026-12-07T08:20:00Z");
    private final ScenarioPlanner planner = new ScenarioPlanner();

    private static ScenarioDefinition scenario(Step... steps) {
        return new ScenarioDefinition("test", "d", List.of(steps));
    }

    private static Step weather(Duration at, Repeat repeat) {
        return new Step(at, repeat, null, new WeatherStep("FCO", WeatherAlert.Phenomenon.STORM,
                WeatherAlert.CapSeverity.SEVERE, Duration.ofHours(1), Duration.ofHours(6), "Storm", 90, false), null);
    }

    @Test
    void speedCompressesEmissionTimesButNotDisruptionTimes() {
        List<PlannedEmission> plan = planner.plan(scenario(weather(Duration.ofMinutes(10), null)), "run-1",
                ANCHOR, RUN_START, 60);

        PlannedEmission only = plan.getFirst();
        assertThat(only.offset()).isEqualTo(Duration.ofSeconds(10));
        WeatherAlert alert = (WeatherAlert) only.message();
        assertThat(alert.issuedAt()).isEqualTo(RUN_START.plusSeconds(10));
        assertThat(alert.effective()).isEqualTo(ANCHOR.plus(Duration.ofHours(1)));
        assertThat(alert.expires()).isEqualTo(ANCHOR.plus(Duration.ofHours(7)));
    }

    @Test
    void repeatsAreSeparateMessagesWithUniqueIds() {
        List<PlannedEmission> plan = planner.plan(scenario(weather(Duration.ZERO, new Repeat(4, Duration.ofMinutes(15)))),
                "run-1", ANCHOR, RUN_START, 60);

        assertThat(plan).extracting(PlannedEmission::offset)
                .containsExactly(Duration.ZERO, Duration.ofSeconds(15), Duration.ofSeconds(30), Duration.ofSeconds(45));
        assertThat(plan).extracting(e -> e.message().sourceEventId())
                .containsExactly("run-1-s0-r0", "run-1-s0-r1", "run-1-s0-r2", "run-1-s0-r3");
    }

    @Test
    void sourceIdsDifferPerRunSoAScenarioCanBeReplayed() {
        ScenarioDefinition s = scenario(weather(Duration.ZERO, null));

        assertThat(planner.plan(s, "run-1", ANCHOR, RUN_START, 60).getFirst().message().sourceEventId())
                .isNotEqualTo(planner.plan(s, "run-2", ANCHOR, RUN_START, 60).getFirst().message().sourceEventId());
    }

    @Test
    void flightStepUsesTheCatalogScheduleAtTheAnchor() {
        Step delay = new Step(Duration.ZERO, null,
                new FlightStep("AZ0203", FlightStatusUpdate.Status.DELAYED, Duration.ofHours(4)), null, null);

        FlightStatusUpdate update = (FlightStatusUpdate) planner.plan(scenario(delay), "r", ANCHOR, RUN_START, 1)
                .getFirst().message();

        assertThat(update.flightNumber()).isEqualTo("AZ0203");
        assertThat(update.origin()).isEqualTo("LHR");
        assertThat(update.scheduledDeparture()).isEqualTo(ANCHOR.plus(Duration.ofHours(4)));
        assertThat(update.estimatedDeparture()).isEqualTo(ANCHOR.plus(Duration.ofHours(8)));
    }

    @Test
    void supplierStepWithoutDurationMeansUntilFurtherNotice() {
        Step closure = new Step(Duration.ZERO, null, null, null,
                new SupplierStep("COACH-BCN", ItemType.COACH, Duration.ofHours(3), null, "strike"));

        SupplierStatusUpdate update = (SupplierStatusUpdate) planner.plan(scenario(closure), "r", ANCHOR, RUN_START, 1)
                .getFirst().message();

        assertThat(update.closedFrom()).isEqualTo(ANCHOR.plus(Duration.ofHours(3)));
        assertThat(update.reopensAt()).isNull();
        assertThat(update.status()).isEqualTo(SupplierStatusUpdate.Status.CLOSED);
    }

    @Test
    void emissionsAreSortedByTimeAcrossSteps() {
        Step late = weather(Duration.ofMinutes(30), null);
        Step early = weather(Duration.ofMinutes(5), null);

        List<FeedMessage> messages = planner.plan(scenario(late, early), "r", ANCHOR, RUN_START, 60).stream()
                .map(PlannedEmission::message).toList();

        assertThat(messages).extracting(FeedMessage::sourceEventId).containsExactly("r-s1-r0", "r-s0-r0");
    }

    @Test
    void unknownFlightOrBadSpeedIsRejected() {
        Step ghost = new Step(Duration.ZERO, null, new FlightStep("ZZ9999", FlightStatusUpdate.Status.CANCELLED, null),
                null, null);

        assertThatIllegalArgumentException().isThrownBy(() -> planner.plan(scenario(ghost), "r", ANCHOR, RUN_START, 1))
                .withMessageContaining("not in the demo catalog");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> planner.plan(scenario(weather(Duration.ZERO, null)), "r", ANCHOR, RUN_START, 0));
    }

    @Test
    void stepsMustCarryExactlyOnePayload() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Step(Duration.ZERO, null, null, null, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new Repeat(3, null));
    }
}
