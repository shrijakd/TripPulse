package com.trippulse.comms.domain;

import com.trippulse.comms.TestFacts;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class FactSheetTest {

    @Test
    void rendersEveryTimeInOneFixedUtcFormat() {
        FactSheet sheet = FactSheet.of(TestFacts.outcome(OutcomeStatus.REBOOKED));

        assertThat(sheet.customerSection())
                .contains("Disruption from: 2026-12-07 10:00 UTC")
                .contains("Disruption until: 2026-12-07 13:00 UTC")
                .contains("Disruption length: 3 hours")
                .contains("New time: 2026-12-08 12:00 UTC to 2026-12-08 14:00 UTC")
                .contains("New confirmation reference: " + TestFacts.HOTEL_REF);
    }

    @Test
    void internalDetailStaysOutOfTheCustomerSection() {
        FactSheet sheet = FactSheet.of(TestFacts.outcome(OutcomeStatus.ROLLED_BACK));

        assertThat(sheet.customerSection()).doesNotContain("saga-7f3e", "HOLD_TOUR", "503", "HOTEL-ROMA-3");
        assertThat(sheet.agentSection()).contains("saga-7f3e", "Failed step: HOLD_TOUR", "503", "HOTEL-ROMA-3");
        assertThat(sheet.customerScope().numbers()).doesNotContain("503");
        assertThat(sheet.agentScope().numbers()).contains("503");
    }

    @Test
    void aFailedSagaShowsNoNewArrangementsBecauseNothingChanged() {
        FactSheet sheet = FactSheet.of(TestFacts.outcome(OutcomeStatus.ROLLED_BACK));

        assertThat(sheet.customerSection())
                .doesNotContain("Hotel Bellavista", TestFacts.HOTEL_REF, "New time")
                .contains("What happened: unchanged");
        assertThat(sheet.customerScope().codes()).doesNotContain(TestFacts.HOTEL_REF);
    }

    @Test
    void internalUrlsAreRemovedFromTheFailureReason() {
        FactSheet sheet = FactSheet.of(TestFacts.outcome(OutcomeStatus.MANUAL_REVIEW));

        assertThat(sheet.agentSection())
                .doesNotContain("http://", "supplier-adapters:8080")
                .contains("tour hold returned 503 from the supplier endpoint");
    }

    @Test
    void scopesHoldExactlyTheNumbersTimesAndCodesOnTheSheet() {
        FactSheet.Scope scope = FactSheet.of(TestFacts.outcome(OutcomeStatus.REBOOKED)).customerScope();

        assertThat(scope.clockTimes()).contains("10:00", "13:00", "14:00", "08:00", "12:00", "16:00");
        assertThat(scope.codes()).contains(TestFacts.BOOKING, TestFacts.HOTEL_REF, TestFacts.TOUR_REF);
        assertThat(scope.numbers()).contains("2026", "12", "7", "8", "3", "204").doesNotContain("49", "15", "5");
    }

    @Test
    void durationsReadNaturally() {
        assertThat(FactSheet.duration(Duration.ofMinutes(45))).isEqualTo("45 minutes");
        assertThat(FactSheet.duration(Duration.ofMinutes(60))).isEqualTo("1 hour");
        assertThat(FactSheet.duration(Duration.ofMinutes(90))).isEqualTo("1 hour 30 minutes");
        assertThat(FactSheet.duration(Duration.ofHours(6))).isEqualTo("6 hours");
    }

    @Test
    void leadingZerosDoNotMakeADifferentNumber() {
        assertThat(FactSheet.Scope.normalise("0204")).isEqualTo("204");
        assertThat(FactSheet.Scope.normalise("00")).isEqualTo("0");
        assertThat(FactSheet.Scope.normalise("7")).isEqualTo("7");
    }
}
