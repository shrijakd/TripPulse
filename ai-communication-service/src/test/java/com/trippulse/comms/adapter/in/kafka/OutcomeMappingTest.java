package com.trippulse.comms.adapter.in.kafka;

import com.trippulse.avro.saga.ItemChange;
import com.trippulse.avro.saga.RebookingOutcome;
import com.trippulse.comms.domain.ChangeAction;
import com.trippulse.comms.domain.OutcomeFacts;
import com.trippulse.comms.domain.OutcomeStatus;
import com.trippulse.contracts.SampleEvents;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutcomeMappingTest {

    @Test
    void mapsEveryFactOfTheOutcome() {
        OutcomeFacts f = OutcomeMapping.toFacts(SampleEvents.rebooked());

        assertThat(f.outcomeId()).isEqualTo("out-1");
        assertThat(f.bookingId()).isEqualTo("BK-1");
        assertThat(f.status()).isEqualTo(OutcomeStatus.REBOOKED);
        assertThat(f.disruptionType()).isEqualTo("FLIGHT_DELAY");
        assertThat(f.severityBand()).isEqualTo("CRITICAL");
        assertThat(f.disruptionWindow().length()).isEqualTo(Duration.ofMinutes(180));
        assertThat(f.customer().firstName()).isEqualTo("Ada");
        assertThat(f.customer().language()).isEqualTo("en");
        assertThat(f.changes()).singleElement().satisfies(c -> {
            assertThat(c.action()).isEqualTo(ChangeAction.RESCHEDULED);
            assertThat(c.newName()).isEqualTo("Colosseum Underground");
            assertThat(c.newReference()).isEqualTo("TR-2");
            assertThat(c.newWindow().start()).isEqualTo(SampleEvents.T0.plus(Duration.ofHours(24)));
        });
        assertThat(f.decidedAt()).isEqualTo(SampleEvents.T0.minusSeconds(298));
    }

    @Test
    void aRescheduledItemWithoutItsNewTimeIsRejectedForTheDlt() {
        RebookingOutcome sample = SampleEvents.rebooked();
        RebookingOutcome broken = RebookingOutcome.newBuilder(sample)
                .setChanges(List.of(ItemChange.newBuilder(sample.getChanges().get(0)).setNewWindow(null).build()))
                .build();

        assertThatThrownBy(() -> OutcomeMapping.toFacts(broken)).isInstanceOf(IllegalArgumentException.class);
    }
}
