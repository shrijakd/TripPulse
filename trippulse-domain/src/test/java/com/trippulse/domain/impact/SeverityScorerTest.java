package com.trippulse.domain.impact;

import com.trippulse.domain.Fixtures;
import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.disruption.AlertLevel;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.shared.DisruptionId;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.domain.shared.ItemId;
import com.trippulse.domain.shared.TimeWindow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

import static com.trippulse.domain.Fixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class SeverityScorerTest {

    private final SeverityScorer scorer = new SeverityScorer();

    private static AffectedItem item(ItemType type, ImpactKind kind, Instant start) {
        return new AffectedItem(ItemId.of(type + "-" + kind), type, TimeWindow.of(start, Duration.ofHours(1)), kind, "r");
    }

    private static Disruption delay(int minutes, AlertLevel level) {
        return new Disruption(DisruptionId.of("D"), "s", DisruptionType.FLIGHT_DELAY, DisruptionSource.SIMULATOR,
                ImpactKey.flight(Fixtures.BA117, Fixtures.DAY), level,
                TimeWindow.of(NOW, Duration.ofMinutes(minutes)), Duration.ofMinutes(minutes), "", NOW);
    }

    @Test
    void scoresTheRomeTripDelayExactlyAndExplainsEveryPoint() {
        // base 40 (180m) + alert HIGH 10 + items (flight 10 + coach 4 + hotel 2.5 + tour 6 = 22.5) + urgency 15
        ImpactAssessment a = new ImpactAnalyzer().assess(Fixtures.flightDelay(180), Fixtures.romeTrip(), NOW)
                .orElseThrow();

        assertThat(a.severity().value()).isEqualTo(88);
        assertThat(a.severity().band()).isEqualTo(SeverityBand.CRITICAL);
        assertThat(a.severity().factors()).containsExactly(
                "base FLIGHT_DELAY(180m) +40",
                "alert HIGH +10",
                "items 1 direct/3 knock-on +22.5",
                "urgency starts within 6h +15");
    }

    @Test
    void minorDelayFarInTheFutureIsLow() {
        // base 15 + alert 0 + flight 10 + no urgency = 25
        Instant inThreeDays = NOW.plus(Duration.ofDays(3));
        SeverityScore score = scorer.score(delay(30, AlertLevel.LOW),
                List.of(item(ItemType.FLIGHT, ImpactKind.DIRECT, inThreeDays)), NOW);

        assertThat(score.value()).isEqualTo(25);
        assertThat(score.band()).isEqualTo(SeverityBand.LOW);
    }

    @Test
    void longerDelaysNeverScoreLower() {
        Instant start = NOW.plus(Duration.ofDays(2));
        List<AffectedItem> flight = List.of(item(ItemType.FLIGHT, ImpactKind.DIRECT, start));

        List<Integer> scores = IntStream.iterate(15, m -> m <= 600, m -> m + 15)
                .mapToObj(m -> scorer.score(delay(m, AlertLevel.MODERATE), flight, NOW).value())
                .toList();

        assertThat(scores).isSorted();
    }

    @ParameterizedTest(name = "lead {0}h -> +{1}")
    @CsvSource({"-1, 15", "0, 15", "6, 15", "7, 8", "24, 8", "25, 0"})
    void urgencyDependsOnTimeUntilEarliestAffectedItem(int leadHours, int expectedUrgency) {
        Instant start = NOW.plus(Duration.ofHours(leadHours));
        int withUrgency = scorer.score(delay(60, AlertLevel.LOW),
                List.of(item(ItemType.HOTEL, ImpactKind.DIRECT, start)), NOW).value();

        // base 20 + hotel 5 = 25 before urgency
        assertThat(withUrgency - 25).isEqualTo(expectedUrgency);
    }

    @Test
    void itemPointsAreCappedSoOneBigBookingCannotDrownOutSeverity() {
        Instant soon = NOW.plus(Duration.ofDays(3));
        List<AffectedItem> many = IntStream.range(0, 20)
                .mapToObj(i -> new AffectedItem(ItemId.of("T" + i), ItemType.TOUR,
                        TimeWindow.of(soon, Duration.ofHours(1)), ImpactKind.DIRECT, "r"))
                .toList();

        SeverityScore score = scorer.score(delay(30, AlertLevel.LOW), many, NOW);

        assertThat(score.value()).isEqualTo(15 + SeverityScorer.MAX_ITEM_POINTS);
    }

    @Test
    void worstCaseIsExactlyOneHundred() {
        Disruption worst = delay(600, AlertLevel.CRITICAL);
        List<AffectedItem> many = IntStream.range(0, 5)
                .mapToObj(i -> new AffectedItem(ItemId.of("T" + i), ItemType.TOUR,
                        TimeWindow.of(NOW, Duration.ofHours(1)), ImpactKind.DIRECT, "r"))
                .toList();

        assertThat(scorer.score(worst, many, NOW).value()).isEqualTo(100);
    }

    @ParameterizedTest
    @CsvSource({"0, LOW", "29, LOW", "30, MEDIUM", "59, MEDIUM", "60, HIGH", "79, HIGH", "80, CRITICAL", "100, CRITICAL"})
    void bandBoundaries(int score, SeverityBand band) {
        assertThat(SeverityBand.of(score)).isEqualTo(band);
    }

    @Test
    void scoreAndBandMustAgree() {
        assertThatIllegalArgumentException().isThrownBy(() -> new SeverityScore(90, SeverityBand.LOW, List.of()));
        assertThatIllegalArgumentException().isThrownBy(() -> SeverityBand.of(101));
    }
}
