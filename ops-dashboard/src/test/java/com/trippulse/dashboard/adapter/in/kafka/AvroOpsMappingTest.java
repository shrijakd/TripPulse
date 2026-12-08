package com.trippulse.dashboard.adapter.in.kafka;

import com.trippulse.contracts.SampleEvents;
import com.trippulse.dashboard.domain.OpsEvent.DisruptionObserved;
import com.trippulse.dashboard.domain.OpsEvent.ImpactObserved;
import com.trippulse.dashboard.domain.OpsEvent.MessageGenerated;
import com.trippulse.dashboard.domain.OpsEvent.OutcomeDecided;
import com.trippulse.dashboard.domain.OpsEvent.SagaProgressed;
import com.trippulse.dashboard.domain.Place;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AvroOpsMappingTest {

    @Test
    void aFlightDelayIsPlacedOnItsRoute() {
        assertThat(AvroOpsMapping.toEvent(SampleEvents.flightDelay())).get()
                .isInstanceOfSatisfying(DisruptionObserved.class, d -> {
                    assertThat(d.key()).isEqualTo("FLT:BA0117:2026-12-07");
                    assertThat(d.scopeType()).isEqualTo("FLIGHT");
                    assertThat(d.alertLevel()).isEqualTo("HIGH");
                    assertThat(d.source()).isEqualTo("FLIGHT_STATUS_FEED");
                    assertThat(d.places()).extracting(Place::code).containsExactly("LHR", "FCO");
                });
        assertThat(AvroOpsMapping.toEvent(SampleEvents.storm())).get()
                .isInstanceOfSatisfying(DisruptionObserved.class,
                        d -> assertThat(d.places()).extracting(Place::code).containsExactly("FCO"));
    }

    @Test
    void anImpactKeepsWhatTheListShows() {
        assertThat(AvroOpsMapping.toEvent(SampleEvents.impactedRomeTrip())).get()
                .isInstanceOfSatisfying(ImpactObserved.class, i -> {
                    assertThat(i.bookingId()).isEqualTo("BK-1");
                    assertThat(i.severityBand()).isEqualTo("CRITICAL");
                    assertThat(i.severityScore()).isEqualTo(88);
                    assertThat(i.affectedItems()).isEqualTo(2);
                    assertThat(i.customer()).isNull();
                });
    }

    @Test
    void progressOutcomeAndMessageMap() {
        assertThat(AvroOpsMapping.toEvent(SampleEvents.holdTourFailed())).get()
                .isInstanceOfSatisfying(SagaProgressed.class, p -> {
                    assertThat(p.step()).isEqualTo("HOLD_TOUR");
                    assertThat(p.sagaStatus()).isEqualTo("COMPENSATING");
                    assertThat(p.sequence()).isEqualTo(4);
                });
        assertThat(AvroOpsMapping.toEvent(SampleEvents.rebooked())).get()
                .isInstanceOfSatisfying(OutcomeDecided.class, o -> {
                    assertThat(o.outcome()).isEqualTo("REBOOKED");
                    assertThat(o.failedStep()).isNull();
                    assertThat(o.customer()).isEqualTo("Ada Lovelace");
                });
        assertThat(AvroOpsMapping.toEvent(SampleEvents.message())).get()
                .isInstanceOfSatisfying(MessageGenerated.class, m -> {
                    assertThat(m.mode()).isEqualTo("LLM");
                    assertThat(m.headline()).isEqualTo("BK-1 rebooked after BA0117 delay");
                    assertThat(m.language()).isEqualTo("en");
                });
    }

    @Test
    void recordsTheDashboardDoesNotShowAreSkipped() {
        assertThat(AvroOpsMapping.toEvent(SampleEvents.romeTrip())).isEmpty();
        assertThat(AvroOpsMapping.toEvent(null)).isEmpty();
    }
}
