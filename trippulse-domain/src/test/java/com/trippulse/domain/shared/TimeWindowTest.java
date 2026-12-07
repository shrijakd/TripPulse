package com.trippulse.domain.shared;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class TimeWindowTest {

    private static final Instant T0 = Instant.parse("2026-12-07T10:00:00Z");

    private static TimeWindow hours(int fromHour, int toHour) {
        return TimeWindow.of(T0.plus(Duration.ofHours(fromHour)), T0.plus(Duration.ofHours(toHour)));
    }

    @Test
    void overlappingWindowsOverlap() {
        assertThat(hours(0, 4).overlaps(hours(3, 6))).isTrue();
        assertThat(hours(3, 6).overlaps(hours(0, 4))).isTrue();
        assertThat(hours(0, 10).overlaps(hours(2, 3))).isTrue();
    }

    @Test
    void backToBackWindowsDoNotOverlapBecauseIntervalsAreHalfOpen() {
        assertThat(hours(0, 2).overlaps(hours(2, 4))).isFalse();
        assertThat(hours(2, 4).overlaps(hours(0, 2))).isFalse();
    }

    @Test
    void disjointWindowsDoNotOverlap() {
        assertThat(hours(0, 1).overlaps(hours(5, 6))).isFalse();
    }

    @Test
    void zeroLengthWindowOverlapsWindowContainingIt() {
        TimeWindow instant = hours(2, 2);
        assertThat(instant.overlaps(hours(0, 4))).isTrue();
        assertThat(hours(0, 4).overlaps(instant)).isTrue();
        assertThat(instant.overlaps(hours(2, 2))).isTrue();
        assertThat(instant.overlaps(hours(3, 4))).isFalse();
    }

    @Test
    void containsIsHalfOpen() {
        TimeWindow w = hours(0, 2);
        assertThat(w.contains(T0)).isTrue();
        assertThat(w.contains(T0.plus(Duration.ofHours(2)))).isFalse();
    }

    @Test
    void rejectsEndBeforeStart() {
        assertThatIllegalArgumentException().isThrownBy(() -> hours(4, 2));
    }

    @Test
    void shiftAndUnion() {
        assertThat(hours(0, 2).shiftedBy(Duration.ofHours(1))).isEqualTo(hours(1, 3));
        assertThat(hours(0, 2).union(hours(5, 6))).isEqualTo(hours(0, 6));
        assertThat(hours(0, 2).duration()).isEqualTo(Duration.ofHours(2));
    }
}
