package com.trippulse.impact.domain;

import com.trippulse.domain.shared.BookingId;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import static com.trippulse.impact.TestData.BA0548;
import static com.trippulse.impact.TestData.T0;
import static com.trippulse.impact.TestData.delay;
import static com.trippulse.impact.TestData.domain;
import static org.assertj.core.api.Assertions.assertThat;

class ImpactIdsTest {

    private final DeduplicationPolicy policy =
            new DeduplicationPolicy(Duration.ofMinutes(30), Duration.ofMinutes(30), Duration.ofMinutes(30));
    private final AlertEpisode rev0 = policy.decide(Optional.empty(), domain(delay("d1", BA0548, 45, T0)), T0).episode();
    private final BookingId bk1 = BookingId.of("BK-1");

    @Test
    void sameInputsSameIdAsAUuid() {
        String id = ImpactIds.of(rev0, bk1, 3);

        assertThat(ImpactIds.of(rev0, bk1, 3)).isEqualTo(id);
        assertThat(UUID.fromString(id).version()).isEqualTo(3);
    }

    @Test
    void newRevisionBookingOrVersionGivesANewId() {
        AlertEpisode rev1 = policy.decide(Optional.of(rev0), domain(delay("d2", BA0548, 120, T0.plusSeconds(60))),
                T0.plusSeconds(60)).episode();
        String id = ImpactIds.of(rev0, bk1, 3);

        assertThat(ImpactIds.of(rev1, bk1, 3)).isNotEqualTo(id);
        assertThat(ImpactIds.of(rev0, BookingId.of("BK-2"), 3)).isNotEqualTo(id);
        assertThat(ImpactIds.of(rev0, bk1, 4)).isNotEqualTo(id);
    }

    @Test
    void mergedAlertsDoNotChangeTheId() {
        AlertEpisode merged = policy.decide(Optional.of(rev0), domain(delay("d2", BA0548, 50, T0.plusSeconds(60))),
                T0.plusSeconds(60)).episode();

        assertThat(ImpactIds.of(merged, bk1, 3)).isEqualTo(ImpactIds.of(rev0, bk1, 3));
    }
}
