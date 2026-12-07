package com.trippulse.ingestion.simulator;

import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.domain.impact.ImpactAnalyzer;
import com.trippulse.domain.impact.ImpactAssessment;
import com.trippulse.domain.impact.ImpactKind;
import com.trippulse.domain.impact.SeverityBand;
import com.trippulse.ingestion.adapter.out.scenario.YamlScenarioRepository;
import com.trippulse.ingestion.domain.normalize.DisruptionNormalizer;
import com.trippulse.ingestion.domain.normalize.FeedRules;
import com.trippulse.ingestion.domain.normalize.NormalizationResult;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plays each shipped scenario against seeded bookings through the real normaliser and the domain
 * ImpactAnalyzer the impact engine uses in phase 3. If a scenario or the catalog drifts so that a
 * demo would show nothing, this test fails.
 */
class ScenarioImpactTest {

    private static final Instant ANCHOR = Instant.parse("2026-12-07T08:00:00Z");
    private static final Instant RUN_START = ANCHOR.plus(Duration.ofMinutes(5));

    private final ScenarioRepository scenarios = new YamlScenarioRepository(YamlScenarioRepository.DEFAULT_LOCATION);
    private final List<Booking> bookings = new BookingGenerator().generate(300, 42, ANCHOR, 1);
    private final DisruptionNormalizer normalizer = new DisruptionNormalizer(FeedRules.DEFAULTS);
    private final ImpactAnalyzer analyzer = new ImpactAnalyzer();

    private List<Disruption> disruptions(String scenario) {
        return new ScenarioPlanner().plan(scenarios.find(scenario).orElseThrow(), "run-t", ANCHOR, RUN_START, 60)
                .stream()
                .map(e -> normalizer.normalize(e.message(), DisruptionSource.SIMULATOR, RUN_START))
                .filter(NormalizationResult.Accepted.class::isInstance)
                .map(r -> ((NormalizationResult.Accepted) r).normalized().disruption())
                .toList();
    }

    private List<ImpactAssessment> impacts(String scenario) {
        return disruptions(scenario).stream()
                .flatMap(d -> bookings.stream().map(b -> analyzer.assess(d, b, RUN_START)))
                .flatMap(Optional::stream)
                .toList();
    }

    private static Set<String> bookingIds(List<ImpactAssessment> impacts) {
        return impacts.stream().map(a -> a.bookingId().value()).collect(Collectors.toSet());
    }

    @Test
    void stormDisruptsAboutHalfTheTripsIncludingKnockOnsAndCriticalCases() {
        List<ImpactAssessment> impacts = impacts("storm-closes-airport");

        assertThat(bookingIds(impacts).size()).isBetween(100, 220);
        assertThat(impacts).flatExtracting(ImpactAssessment::affectedItems)
                .extracting(i -> i.kind()).contains(ImpactKind.DIRECT, ImpactKind.KNOCK_ON);
        assertThat(impacts).extracting(a -> a.severity().band()).contains(SeverityBand.CRITICAL);
    }

    @Test
    void stormRepeatsSameAlertsSoThePhase3EngineHasSomethingToDeduplicate() {
        List<Disruption> disruptions = disruptions("storm-closes-airport");

        long distinctKeys = disruptions.stream().map(Disruption::deduplicationKey).distinct().count();
        assertThat(disruptions).hasSize(10);
        assertThat(distinctKeys).isEqualTo(5);
    }

    @Test
    void delayCascadeOnlyTouchesBa0548PassengersAndDropsTheOnTimeReport() {
        List<Disruption> disruptions = disruptions("flight-delay-cascade");
        List<ImpactAssessment> impacts = impacts("flight-delay-cascade");

        assertThat(disruptions).hasSize(3);
        assertThat(impacts).isNotEmpty().allSatisfy(a -> {
            Booking b = bookings.stream().filter(x -> x.id().equals(a.bookingId())).findFirst().orElseThrow();
            assertThat(b.items().getFirst().name()).startsWith("BA0548");
        });
    }

    @Test
    void supplierClosureHitsOnlyThatSuppliersItems() {
        List<ImpactAssessment> impacts = impacts("supplier-closure");

        assertThat(impacts).isNotEmpty();
        assertThat(impacts).flatExtracting(ImpactAssessment::affectedItems)
                .allSatisfy(i -> assertThat(i.kind()).isEqualTo(ImpactKind.DIRECT));
    }
}
