package com.trippulse.domain.impact;

import com.trippulse.domain.Fixtures;
import com.trippulse.domain.booking.BookingStatus;
import com.trippulse.domain.disruption.AlertLevel;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.shared.DisruptionId;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.domain.shared.SupplierId;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static com.trippulse.domain.Fixtures.FCO;
import static com.trippulse.domain.Fixtures.LHR;
import static com.trippulse.domain.Fixtures.NOW;
import static com.trippulse.domain.Fixtures.window;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

class ImpactAnalyzerTest {

    private final ImpactAnalyzer analyzer = new ImpactAnalyzer();

    /** itemId to impact kind, for compact assertions. */
    private Map<String, ImpactKind> impacts(Disruption disruption) {
        Optional<ImpactAssessment> assessment = analyzer.assess(disruption, Fixtures.romeTrip(), NOW);
        return assessment.map(a -> a.affectedItems().stream()
                        .collect(Collectors.toMap(i -> i.itemId().value(), AffectedItem::kind)))
                .orElse(Map.of());
    }

    @Nested
    class FlightDelays {

        @Test
        void longDelayKnocksOnEverythingBeforeArrivalPlusConnectionBuffer() {
            // Lands 15:30 instead of 12:30; reachable from 17:00. Coach 13:00, hotel 15:00, tour 16:00 lost.
            assertThat(impacts(Fixtures.flightDelay(180))).containsOnly(
                    entry("F1", ImpactKind.DIRECT),
                    entry("C1", ImpactKind.KNOCK_ON),
                    entry("H1", ImpactKind.KNOCK_ON),
                    entry("T1", ImpactKind.KNOCK_ON));
        }

        @Test
        void shortDelayOnlyKnocksOnTheTightConnection() {
            // Lands 13:00; reachable from 14:30. Only the 13:00 coach is lost.
            assertThat(impacts(Fixtures.flightDelay(30))).containsOnly(
                    entry("F1", ImpactKind.DIRECT),
                    entry("C1", ImpactKind.KNOCK_ON));
        }

        @Test
        void delayOfSameFlightNumberOnAnotherDayIsIgnored() {
            Disruption otherDay = new Disruption(DisruptionId.of("D-x"), "s", DisruptionType.FLIGHT_DELAY,
                    DisruptionSource.FLIGHT_STATUS_FEED,
                    ImpactKey.flight(Fixtures.BA117, Fixtures.DAY.plusDays(1)), AlertLevel.HIGH,
                    window(8, 10, 0, 8, 13, 0), Duration.ofHours(3), "", NOW);

            assertThat(analyzer.assess(otherDay, Fixtures.romeTrip(), NOW)).isEmpty();
        }

        @Test
        void reasonsAreFactual() {
            ImpactAssessment a = analyzer.assess(Fixtures.flightDelay(180), Fixtures.romeTrip(), NOW).orElseThrow();

            assertThat(a.directItems()).singleElement()
                    .extracting(AffectedItem::reason).isEqualTo("FLIGHT_DELAY on FLT:BA0117:2026-12-07 (+180 min)");
            assertThat(a.knockOnItems()).first().extracting(AffectedItem::reason).asString()
                    .contains("before BA0117 arrival + 90 min connection");
        }
    }

    @Test
    void cancellationAssumesNextDayReaccommodation() {
        // Reachable from 8 Dec 14:00, so the 09:00 guide is lost too, but not the 10 Dec flight home.
        assertThat(impacts(Fixtures.flightCancellation())).containsOnly(
                entry("F1", ImpactKind.DIRECT),
                entry("C1", ImpactKind.KNOCK_ON),
                entry("H1", ImpactKind.KNOCK_ON),
                entry("T1", ImpactKind.KNOCK_ON),
                entry("G1", ImpactKind.KNOCK_ON));
    }

    @Nested
    class LocationEvents {

        @Test
        void airportClosureAtDestinationHitsArrivingFlightAndKnocksOnUntilReopening() {
            // FCO closed 11:00-17:00. Lands at reopening 17:00; reachable from 18:30.
            Disruption closure = Fixtures.locationEvent(DisruptionType.AIRPORT_CLOSURE, FCO, window(7, 11, 0, 7, 17, 0));

            assertThat(impacts(closure)).containsOnly(
                    entry("F1", ImpactKind.DIRECT),
                    entry("C1", ImpactKind.KNOCK_ON),
                    entry("H1", ImpactKind.KNOCK_ON),
                    entry("T1", ImpactKind.KNOCK_ON));
        }

        @Test
        void airportClosureDoesNotDirectlyHitHotelsInTheSameMetroArea() {
            // Closure after the outbound flight landed: only things that use the airport matter.
            Disruption closure = Fixtures.locationEvent(DisruptionType.AIRPORT_CLOSURE, FCO, window(7, 14, 0, 7, 20, 0));

            assertThat(analyzer.assess(closure, Fixtures.romeTrip(), NOW)).isEmpty();
        }

        @Test
        void originClosureAfterDepartureDoesNotHitTheFlight() {
            Disruption closure = Fixtures.locationEvent(DisruptionType.AIRPORT_CLOSURE, LHR, window(7, 11, 0, 7, 17, 0));

            assertThat(analyzer.assess(closure, Fixtures.romeTrip(), NOW)).isEmpty();
        }

        @Test
        void originClosureBeforeDepartureHoldsTheFlightOnTheGround() {
            // LHR closed 09:00-13:00: departs 13:00 instead of 10:00, lands 15:30, reachable 17:00.
            Disruption closure = Fixtures.locationEvent(DisruptionType.AIRPORT_CLOSURE, LHR, window(7, 9, 0, 7, 13, 0));

            assertThat(impacts(closure)).containsOnly(
                    entry("F1", ImpactKind.DIRECT),
                    entry("C1", ImpactKind.KNOCK_ON),
                    entry("H1", ImpactKind.KNOCK_ON),
                    entry("T1", ImpactKind.KNOCK_ON));
        }

        @Test
        void severeWeatherHitsOutdoorItemsButNotHotelStays() {
            Disruption storm = Fixtures.locationEvent(DisruptionType.SEVERE_WEATHER, FCO, window(8, 8, 0, 8, 12, 0));

            assertThat(impacts(storm)).containsOnly(entry("G1", ImpactKind.DIRECT));
        }

        @Test
        void weatherOutsideTheTripWindowIsIgnored() {
            Disruption storm = Fixtures.locationEvent(DisruptionType.SEVERE_WEATHER, FCO, window(20, 0, 0, 21, 0, 0));

            assertThat(analyzer.assess(storm, Fixtures.romeTrip(), NOW)).isEmpty();
        }
    }

    @Test
    void supplierClosureHitsOnlyThatSuppliersItemsInTheWindow() {
        Disruption closure = Fixtures.supplierClosure(Fixtures.TOUR_OPERATOR, window(7, 0, 0, 8, 0, 0));

        assertThat(impacts(closure)).containsOnly(entry("T1", ImpactKind.DIRECT));
    }

    @Test
    void airlineClosureTreatsFlightAsCancelled() {
        Disruption strike = Fixtures.supplierClosure(SupplierId.of("BA"), window(7, 0, 0, 7, 23, 0));

        assertThat(impacts(strike)).containsEntry("F1", ImpactKind.DIRECT).containsEntry("G1", ImpactKind.KNOCK_ON);
    }

    @Test
    void knockOnItemsCanResumeOnceTheTravellerArrivesAndADelayedFlightHasNoResumeTime() {
        ImpactAssessment a = analyzer.assess(Fixtures.flightDelay(180), Fixtures.romeTrip(), NOW).orElseThrow();

        // lands 12:30 + 3h = 15:30, plus the 90 min connection buffer
        assertThat(a.affectedItems()).extracting(i -> i.itemId().value() + "@" + i.resumeTime().map(Object::toString).orElse("-"))
                .containsExactly("F1@-", "C1@" + Fixtures.at(7, 17, 0), "H1@" + Fixtures.at(7, 17, 0),
                        "T1@" + Fixtures.at(7, 17, 0));
    }

    @Test
    void directlyHitItemCanResumeWhenTheDisruptionEnds() {
        Disruption strike = Fixtures.supplierClosure(Fixtures.TOUR_OPERATOR, window(7, 0, 0, 8, 0, 0));

        ImpactAssessment a = analyzer.assess(strike, Fixtures.romeTrip(), NOW).orElseThrow();

        assertThat(a.affectedItems()).singleElement()
                .satisfies(i -> assertThat(i.availableFrom()).isEqualTo(Fixtures.at(8, 0, 0)));
    }

    @Test
    void inactiveBookingsAreNeverAssessed() {
        assertThat(analyzer.assess(Fixtures.flightDelay(180), Fixtures.romeTrip(BookingStatus.CANCELLED), NOW))
                .isEmpty();
    }

    @Test
    void assessmentCarriesIdsScoreAndTimestamp() {
        ImpactAssessment a = analyzer.assess(Fixtures.flightDelay(180), Fixtures.romeTrip(), NOW).orElseThrow();

        assertThat(a.disruptionId().value()).isEqualTo("D-delay-180");
        assertThat(a.bookingId().value()).isEqualTo("BK-1");
        assertThat(a.assessedAt()).isEqualTo(NOW);
        assertThat(a.severity().band()).isEqualTo(SeverityBand.CRITICAL);
    }
}
