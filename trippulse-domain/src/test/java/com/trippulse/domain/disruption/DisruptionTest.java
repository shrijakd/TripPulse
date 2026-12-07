package com.trippulse.domain.disruption;

import com.trippulse.domain.Fixtures;
import com.trippulse.domain.shared.DisruptionId;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.domain.shared.TimeWindow;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static com.trippulse.domain.Fixtures.FCO;
import static com.trippulse.domain.Fixtures.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class DisruptionTest {

    private static final TimeWindow WINDOW = Fixtures.window(7, 10, 0, 7, 16, 0);

    private static Disruption build(DisruptionType type, ImpactKey scope, Duration delay) {
        return new Disruption(DisruptionId.of("D-1"), "src-1", type, DisruptionSource.SIMULATOR, scope,
                AlertLevel.HIGH, WINDOW, delay, null, NOW);
    }

    @Test
    void rejectsScopeThatDoesNotMatchType() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> build(DisruptionType.FLIGHT_DELAY, ImpactKey.location(FCO), Duration.ofMinutes(30)))
                .withMessageContaining("must be scoped to FLIGHT");
    }

    @Test
    void flightDelayNeedsPositiveDelay() {
        ImpactKey flight = ImpactKey.flight(Fixtures.BA117, Fixtures.DAY);
        assertThatIllegalArgumentException().isThrownBy(() -> build(DisruptionType.FLIGHT_DELAY, flight, null));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> build(DisruptionType.FLIGHT_DELAY, flight, Duration.ofMinutes(-5)));
    }

    @Test
    void otherTypesMustNotCarryADelay() {
        assertThatIllegalArgumentException().isThrownBy(
                () -> build(DisruptionType.AIRPORT_CLOSURE, ImpactKey.location(FCO), Duration.ofMinutes(30)));
    }

    @Test
    void defaultsMissingDelayAndDescription() {
        Disruption d = build(DisruptionType.AIRPORT_CLOSURE, ImpactKey.location(FCO), null);
        assertThat(d.delay()).isZero();
        assertThat(d.description()).isEmpty();
    }

    @Test
    void deduplicationKeyCombinesTypeAndScope() {
        Disruption d = build(DisruptionType.SEVERE_WEATHER, ImpactKey.location(FCO), null);
        assertThat(d.deduplicationKey()).isEqualTo("SEVERE_WEATHER|LOC:FCO");
    }
}
