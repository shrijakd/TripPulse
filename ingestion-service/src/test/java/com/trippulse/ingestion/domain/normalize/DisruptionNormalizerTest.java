package com.trippulse.ingestion.domain.normalize;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.disruption.AlertLevel;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.shared.TimeWindow;
import com.trippulse.ingestion.domain.feed.FeedMessage;
import com.trippulse.ingestion.domain.feed.FlightStatusUpdate;
import com.trippulse.ingestion.domain.feed.SupplierStatusUpdate;
import com.trippulse.ingestion.domain.feed.WeatherAlert;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.Instant;

import static com.trippulse.ingestion.FeedSamples.DEPARTURE;
import static com.trippulse.ingestion.FeedSamples.NOW;
import static com.trippulse.ingestion.FeedSamples.cancelled;
import static com.trippulse.ingestion.FeedSamples.closed;
import static com.trippulse.ingestion.FeedSamples.delayed;
import static com.trippulse.ingestion.FeedSamples.onTime;
import static com.trippulse.ingestion.FeedSamples.storm;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class DisruptionNormalizerTest {

    private final DisruptionNormalizer normalizer = new DisruptionNormalizer(FeedRules.DEFAULTS);

    private NormalizedDisruption accepted(FeedMessage message) {
        NormalizationResult result = normalizer.normalize(message, DisruptionSource.FLIGHT_STATUS_FEED, NOW);
        assertThat(result).isInstanceOf(NormalizationResult.Accepted.class);
        return ((NormalizationResult.Accepted) result).normalized();
    }

    private String ignoredReason(FeedMessage message) {
        NormalizationResult result = normalizer.normalize(message, DisruptionSource.FLIGHT_STATUS_FEED, NOW);
        assertThat(result).isInstanceOf(NormalizationResult.Ignored.class);
        return ((NormalizationResult.Ignored) result).reason();
    }

    @Nested
    class Flights {

        @Test
        void delayBecomesFlightDelayKeyedByCanonicalFlightAndUtcDate() {
            NormalizedDisruption n = accepted(delayed("u1", Duration.ofMinutes(180)));
            Disruption d = n.disruption();

            assertThat(d.type()).isEqualTo(DisruptionType.FLIGHT_DELAY);
            assertThat(d.scope().value()).isEqualTo("FLT:BA0117:2026-12-07");
            assertThat(d.delay()).isEqualTo(Duration.ofMinutes(180));
            assertThat(d.level()).isEqualTo(AlertLevel.HIGH);
            assertThat(d.window()).isEqualTo(TimeWindow.of(DEPARTURE, Duration.ofMinutes(180)));
            assertThat(d.sourceEventId()).isEqualTo("u1");
            assertThat(d.description()).isEqualTo("BA0117 LHR-FCO delayed 180 min");
            assertThat(n.details()).isEqualTo(new DisruptionDetails.Flight("BA0117", "LHR", "FCO", DEPARTURE,
                    DEPARTURE.plus(Duration.ofMinutes(180)), 180));
        }

        @Test
        void shortDelaysAreNoise() {
            assertThat(ignoredReason(delayed("u1", Duration.ofMinutes(10))))
                    .isEqualTo("delay of 10 min is below the 15 min threshold");
        }

        @Test
        void delayAtTheThresholdIsPublished() {
            assertThat(accepted(delayed("u1", Duration.ofMinutes(15))).disruption().level()).isEqualTo(AlertLevel.LOW);
        }

        @Test
        void secondsAreTruncatedSoDelaysAreWholeMinutes() {
            assertThat(accepted(delayed("u1", Duration.ofSeconds(20 * 60 + 59))).disruption().delay())
                    .isEqualTo(Duration.ofMinutes(20));
        }

        @Test
        void onTimeFlightsNeedNoAction() {
            assertThat(ignoredReason(onTime("u1"))).isEqualTo("status ON_TIME needs no action");
        }

        @Test
        void estimatedTimeWinsOverAnOptimisticStatus() {
            FlightStatusUpdate lying = new FlightStatusUpdate("u1", "BA117", "LHR", "FCO", DEPARTURE,
                    DEPARTURE.plus(Duration.ofMinutes(50)), FlightStatusUpdate.Status.ON_TIME, NOW);

            assertThat(accepted(lying).disruption().type()).isEqualTo(DisruptionType.FLIGHT_DELAY);
        }

        @Test
        void cancellationCoversTheNextTwentyFourHours() {
            Disruption d = accepted(cancelled("u1")).disruption();

            assertThat(d.type()).isEqualTo(DisruptionType.FLIGHT_CANCELLATION);
            assertThat(d.level()).isEqualTo(AlertLevel.HIGH);
            assertThat(d.delay()).isZero();
            assertThat(d.window()).isEqualTo(TimeWindow.of(DEPARTURE, Duration.ofHours(24)));
        }

        @ParameterizedTest(name = "{0} min -> {1}")
        @CsvSource({"15, LOW", "59, LOW", "60, MODERATE", "119, MODERATE", "120, HIGH", "239, HIGH", "240, CRITICAL"})
        void delayToAlertLevel(int minutes, AlertLevel level) {
            assertThat(DisruptionNormalizer.delayLevel(Duration.ofMinutes(minutes))).isEqualTo(level);
        }

        @Test
        void delayedUpdateWithoutEstimateIsMalformed() {
            assertThatIllegalArgumentException().isThrownBy(() -> new FlightStatusUpdate("u1", "BA117", "LHR", "FCO",
                    DEPARTURE, null, FlightStatusUpdate.Status.DELAYED, NOW));
        }

        @Test
        void invalidFlightNumberIsMalformed() {
            assertThatIllegalArgumentException().isThrownBy(() -> new FlightStatusUpdate("u1", "B", "LHR", "FCO",
                    DEPARTURE, null, FlightStatusUpdate.Status.CANCELLED, NOW));
        }
    }

    @Nested
    class Weather {

        @Test
        void severeWarningBecomesSevereWeatherAtTheLocation() {
            NormalizedDisruption n = accepted(storm("w1", WeatherAlert.CapSeverity.SEVERE, false));

            assertThat(n.disruption().type()).isEqualTo(DisruptionType.SEVERE_WEATHER);
            assertThat(n.disruption().scope().value()).isEqualTo("LOC:FCO");
            assertThat(n.disruption().level()).isEqualTo(AlertLevel.HIGH);
            assertThat(n.disruption().description()).isEqualTo("Severe thunderstorm warning for Rome");
            assertThat(n.details()).isEqualTo(new DisruptionDetails.Weather("STORM", "Severe thunderstorm warning for Rome", 95));
        }

        @Test
        void closureNoticeBecomesCriticalAirportClosure() {
            Disruption d = accepted(storm("w1", WeatherAlert.CapSeverity.SEVERE, true)).disruption();

            assertThat(d.type()).isEqualTo(DisruptionType.AIRPORT_CLOSURE);
            assertThat(d.level()).isEqualTo(AlertLevel.CRITICAL);
        }

        @ParameterizedTest
        @CsvSource({"MODERATE, MODERATE", "SEVERE, HIGH", "EXTREME, CRITICAL"})
        void capSeverityMapsToAlertLevel(WeatherAlert.CapSeverity severity, AlertLevel level) {
            assertThat(accepted(storm("w1", severity, false)).disruption().level()).isEqualTo(level);
        }

        @Test
        void minorAlertsAreIgnoredUnlessTheyCloseTheAirport() {
            assertThat(ignoredReason(storm("w1", WeatherAlert.CapSeverity.MINOR, false)))
                    .isEqualTo("minor weather alert without closure");
            assertThat(accepted(storm("w2", WeatherAlert.CapSeverity.MINOR, true)).disruption().type())
                    .isEqualTo(DisruptionType.AIRPORT_CLOSURE);
        }

        @Test
        void expiredAlertsAreIgnored() {
            WeatherAlert old = new WeatherAlert("w1", "FCO", WeatherAlert.Phenomenon.FOG, WeatherAlert.CapSeverity.SEVERE,
                    NOW.minus(Duration.ofHours(5)), NOW.minus(Duration.ofHours(1)), "", null, false, NOW);

            assertThat(ignoredReason(old)).startsWith("alert expired");
        }

        @Test
        void missingHeadlineFallsBackToPhenomenonAndPlace() {
            WeatherAlert bare = new WeatherAlert("w1", "fco", null, WeatherAlert.CapSeverity.SEVERE,
                    NOW, NOW.plus(Duration.ofHours(1)), null, null, false, NOW);

            assertThat(accepted(bare).disruption().description()).isEqualTo("OTHER at FCO");
        }

        @Test
        void expiryMustFollowEffectiveTime() {
            assertThatIllegalArgumentException().isThrownBy(() -> new WeatherAlert("w1", "FCO", null,
                    WeatherAlert.CapSeverity.SEVERE, NOW, NOW, "", null, false, NOW));
        }
    }

    @Nested
    class Suppliers {

        @Test
        void shortClosureIsModerate() {
            NormalizedDisruption n = accepted(closed("s1", Duration.ofHours(6)));
            Disruption d = n.disruption();

            assertThat(d.type()).isEqualTo(DisruptionType.SUPPLIER_CLOSURE);
            assertThat(d.scope().value()).isEqualTo("SUP:TOUR-FCO-COLOSSEUM");
            assertThat(d.level()).isEqualTo(AlertLevel.MODERATE);
            assertThat(d.window().duration()).isEqualTo(Duration.ofHours(6));
            assertThat(d.description()).isEqualTo("TOUR TOUR-FCO-COLOSSEUM closed: Staff strike");
            assertThat(n.details()).isInstanceOfSatisfying(DisruptionDetails.Supplier.class,
                    s -> assertThat(s.supplierType()).isEqualTo(ItemType.TOUR));
        }

        @Test
        void dayLongClosureIsHigh() {
            assertThat(accepted(closed("s1", Duration.ofHours(48))).disruption().level()).isEqualTo(AlertLevel.HIGH);
        }

        @Test
        void untilFurtherNoticeUsesTheDefaultHorizon() {
            Disruption d = accepted(closed("s1", null)).disruption();

            assertThat(d.window().duration()).isEqualTo(FeedRules.DEFAULTS.defaultSupplierClosure());
        }

        @Test
        void missingClosedFromMeansFromReportTime() {
            SupplierStatusUpdate now = new SupplierStatusUpdate("s1", "COACH-BCN", ItemType.COACH,
                    SupplierStatusUpdate.Status.CLOSED, null, NOW.plus(Duration.ofHours(3)), null, NOW);

            assertThat(accepted(now).disruption().window()).isEqualTo(TimeWindow.of(NOW, Duration.ofHours(3)));
        }

        @Test
        void reopeningIsNotADisruption() {
            SupplierStatusUpdate open = new SupplierStatusUpdate("s1", "COACH-BCN", ItemType.COACH,
                    SupplierStatusUpdate.Status.OPEN, null, null, null, NOW);

            assertThat(ignoredReason(open)).isEqualTo("supplier COACH-BCN reports OPEN");
        }
    }

    @Nested
    class EventIdentity {

        @Test
        void sameSourceMessageAlwaysGetsTheSameEventId() {
            var first = normalizer.normalize(delayed("u1", Duration.ofHours(1)), DisruptionSource.FLIGHT_STATUS_FEED, NOW);
            var replay = normalizer.normalize(delayed("u1", Duration.ofHours(2)), DisruptionSource.FLIGHT_STATUS_FEED,
                    NOW.plusSeconds(60));

            assertThat(replay.eventId()).isEqualTo(first.eventId());
        }

        @Test
        void sameIdFromAnotherSourceIsADifferentEvent() {
            assertThat(EventIds.forSourceEvent(DisruptionSource.SIMULATOR, "u1"))
                    .isNotEqualTo(EventIds.forSourceEvent(DisruptionSource.FLIGHT_STATUS_FEED, "u1"));
        }

        @Test
        void ignoredMessagesStillCarryTheirEventId() {
            assertThat(normalizer.normalize(onTime("u1"), DisruptionSource.FLIGHT_STATUS_FEED, NOW).eventId())
                    .isEqualTo(EventIds.forSourceEvent(DisruptionSource.FLIGHT_STATUS_FEED, "u1"));
        }

        @Test
        void eventIdIsAUuid() {
            String id = EventIds.forSourceEvent(DisruptionSource.WEATHER_FEED, "w1").value();
            assertThat(java.util.UUID.fromString(id)).hasToString(id);
        }
    }

    @Test
    void occurredAtIsTheReportTimeNotProcessingTime() {
        Instant reported = NOW.minusSeconds(90);
        FlightStatusUpdate late = new FlightStatusUpdate("u1", "BA117", "LHR", "FCO", DEPARTURE, null,
                FlightStatusUpdate.Status.CANCELLED, reported);

        assertThat(accepted(late).disruption().occurredAt()).isEqualTo(reported);
    }
}
