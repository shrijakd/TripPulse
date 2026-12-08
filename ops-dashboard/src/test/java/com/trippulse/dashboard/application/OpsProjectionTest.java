package com.trippulse.dashboard.application;

import com.trippulse.dashboard.application.LiveUpdates.OpsDelta;
import com.trippulse.dashboard.application.LiveUpdates.OpsSnapshot;
import com.trippulse.dashboard.application.port.out.DashboardMetrics;
import com.trippulse.dashboard.domain.OpsView;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static com.trippulse.dashboard.domain.Events.FCO;
import static com.trippulse.dashboard.domain.Events.alert;
import static com.trippulse.dashboard.domain.Events.impact;
import static com.trippulse.dashboard.domain.Events.progress;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpsProjectionTest {

    final List<OpsDelta> published = new ArrayList<>();
    final Clock clock = Clock.fixed(Instant.parse("2026-12-07T10:05:00Z"), ZoneOffset.UTC);

    OpsProjection projection(int maxPerDelta) {
        return new OpsProjection(new OpsView(OpsView.Limits.defaults()), published::add, DashboardMetrics.NOOP, clock,
                maxPerDelta);
    }

    @Test
    void eachChangingEventBumpsTheVersionAndDuplicatesDoNot() {
        OpsProjection p = projection(200);
        p.apply(List.of(alert("e1", FCO, "HIGH", 0), alert("e1", FCO, "HIGH", 0), impact("BK-1", FCO, 1)));

        assertThat(p.version()).isEqualTo(2);
    }

    @Test
    void aFlushSendsEachTouchedEntityOnceInItsCurrentState() {
        OpsProjection p = projection(200);
        p.apply(List.of(progress("s1", "BK-1", 1, "FIND_ALTERNATIVES", "STARTED", "RUNNING", 1),
                progress("s1", "BK-1", 2, "HOLD_HOTEL", "STARTED", "RUNNING", 2)));

        p.flush();

        assertThat(published).hasSize(1);
        OpsDelta delta = published.getFirst();
        assertThat(delta.fromVersion()).isZero();
        assertThat(delta.toVersion()).isEqualTo(2);
        assertThat(delta.sagas()).singleElement().satisfies(s -> assertThat(s.step()).isEqualTo("HOLD_HOTEL"));
        assertThat(delta.bookings()).hasSize(1);
    }

    @Test
    void nothingIsSentWhenNothingChanged() {
        OpsProjection p = projection(200);
        p.flush();
        p.apply(List.of(alert("e1", FCO, "HIGH", 0)));
        p.flush();
        p.flush();

        assertThat(published).hasSize(1);
    }

    @Test
    void consecutiveDeltasChainTheirVersions() {
        OpsProjection p = projection(200);
        p.apply(List.of(alert("e1", FCO, "HIGH", 0)));
        p.flush();
        p.apply(List.of(impact("BK-1", FCO, 1)));
        p.flush();

        assertThat(published).extracting(OpsDelta::fromVersion).containsExactly(0L, 1L);
        assertThat(published).extracting(OpsDelta::toVersion).containsExactly(1L, 2L);
    }

    @Test
    void aLargeBatchIsSplitAndEveryPartCarriesTheSameVersions() {
        OpsProjection p = projection(3);
        List<com.trippulse.dashboard.domain.OpsEvent> storm = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            storm.add(impact("BK-" + i, FCO, i));
        }
        p.apply(storm);

        p.flush();

        assertThat(published).hasSize(2);
        assertThat(published).allSatisfy(d -> {
            assertThat(d.fromVersion()).isZero();
            assertThat(d.toVersion()).isEqualTo(5);
            assertThat(d.size()).isLessThanOrEqualTo(3);
        });
        assertThat(published.stream().mapToInt(OpsDelta::size).sum()).isEqualTo(5);
    }

    @Test
    void evictionIsSentAsRemovals() {
        OpsProjection p = new OpsProjection(new OpsView(new OpsView.Limits(10, 5, 15, Duration.ofMinutes(1))),
                published::add, DashboardMetrics.NOOP, clock, 200);
        p.apply(List.of(alert("e1", FCO, "HIGH", -3 * 3600)));   // window ended two hours before the clock
        p.flush();

        assertThat(published).hasSize(1);
        assertThat(published.getFirst().removed().disruptions()).containsExactly(FCO);
        assertThat(published.getFirst().disruptions()).isEmpty();
    }

    @Test
    void theSnapshotSaysWhichVersionItReflects() {
        OpsProjection p = projection(200);
        p.apply(List.of(alert("e1", FCO, "HIGH", 0), impact("BK-1", FCO, 1)));

        OpsSnapshot snapshot = p.snapshot();

        assertThat(snapshot.version()).isEqualTo(2);
        assertThat(snapshot.disruptions()).hasSize(1);
        assertThat(snapshot.bookings()).hasSize(1);
        assertThat(snapshot.at()).isEqualTo(clock.instant());
    }

    @Test
    void theDeltaSizeMustBePositive() {
        assertThatThrownBy(() -> projection(0)).isInstanceOf(IllegalArgumentException.class);
    }
}
