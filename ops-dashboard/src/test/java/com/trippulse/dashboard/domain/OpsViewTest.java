package com.trippulse.dashboard.domain;

import com.trippulse.dashboard.domain.Views.BookingView;
import com.trippulse.dashboard.domain.Views.SagaView;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static com.trippulse.dashboard.domain.Events.FCO;
import static com.trippulse.dashboard.domain.Events.alert;
import static com.trippulse.dashboard.domain.Events.at;
import static com.trippulse.dashboard.domain.Events.impact;
import static com.trippulse.dashboard.domain.Events.message;
import static com.trippulse.dashboard.domain.Events.outcome;
import static com.trippulse.dashboard.domain.Events.progress;
import static org.assertj.core.api.Assertions.assertThat;

class OpsViewTest {

    OpsView view = new OpsView(OpsView.Limits.defaults());

    @Test
    void reissuedAlertsFoldIntoOneDisruptionAndARedeliveryChangesNothing() {
        view.apply(alert("e1", FCO, "HIGH", 0));
        Changes second = view.apply(alert("e2", FCO, "CRITICAL", 60));
        Changes redelivered = view.apply(alert("e2", FCO, "CRITICAL", 60));

        assertThat(second.disruptions()).containsExactly(FCO);
        assertThat(redelivered.isEmpty()).isTrue();
        Views.DisruptionView d = view.disruption(FCO).orElseThrow();
        assertThat(d.alertCount()).isEqualTo(2);
        assertThat(d.alertLevel()).isEqualTo("CRITICAL");
        assertThat(d.firstAlertAt()).isEqualTo(at(0));
        assertThat(d.places()).extracting(Place::code).containsExactly("FCO");
    }

    @Test
    void anOlderAlertArrivingLateIsCountedButDoesNotOverwriteTheLatest() {
        view.apply(alert("e2", FCO, "CRITICAL", 60));
        view.apply(alert("e1", FCO, "HIGH", 0));

        Views.DisruptionView d = view.disruption(FCO).orElseThrow();
        assertThat(d.alertCount()).isEqualTo(2);
        assertThat(d.alertLevel()).isEqualTo("CRITICAL");
        assertThat(d.firstAlertAt()).isEqualTo(at(0));
        assertThat(d.lastAlertAt()).isEqualTo(at(60));
    }

    @Test
    void anImpactCountsTowardsItsDisruption() {
        view.apply(alert("e1", FCO, "HIGH", 0));
        Changes changes = view.apply(impact("BK-1", FCO, 5));
        view.apply(impact("BK-2", FCO, 6));
        Changes again = view.apply(impact("BK-1", FCO, 7));

        assertThat(changes.bookings()).containsExactly("BK-1");
        assertThat(changes.disruptions()).containsExactly(FCO);
        assertThat(again.disruptions()).isEmpty();
        assertThat(view.disruption(FCO).orElseThrow().affectedBookings()).isEqualTo(2);
    }

    @Test
    void progressBeforeTheImpactStillBuildsTheBooking() {
        view.apply(progress("s1", "BK-1", 1, "FIND_ALTERNATIVES", "STARTED", "RUNNING", 10));
        view.apply(impact("BK-1", FCO, 5));

        BookingView b = view.booking("BK-1").orElseThrow();
        assertThat(b.latestSagaId()).isEqualTo("s1");
        assertThat(b.sagaStatus()).isEqualTo("RUNNING");
        assertThat(b.customer()).isEqualTo("Ada BK-1");
        assertThat(b.severityBand()).isEqualTo("HIGH");
    }

    @Test
    void staleOrDuplicateProgressIsIgnored() {
        view.apply(progress("s1", "BK-1", 2, "HOLD_HOTEL", "SUCCEEDED", "RUNNING", 10));
        Changes duplicate = view.apply(progress("s1", "BK-1", 2, "HOLD_HOTEL", "SUCCEEDED", "RUNNING", 10));
        Changes stale = view.apply(progress("s1", "BK-1", 1, "FIND_ALTERNATIVES", "SUCCEEDED", "RUNNING", 5));

        assertThat(duplicate.isEmpty()).isTrue();
        assertThat(stale.isEmpty()).isTrue();
        SagaView s = view.saga("s1").orElseThrow();
        assertThat(s.step()).isEqualTo("HOLD_HOTEL");
        assertThat(s.timeline()).hasSize(1);
    }

    @Test
    void anOutcomeIsFinalEvenIfProgressArrivesAfterIt() {
        view.apply(outcome("s1", "BK-1", "ROLLED_BACK", 30));
        view.apply(progress("s1", "BK-1", 7, "HOLD_TOUR", "COMPENSATED", "COMPENSATING", 29));

        SagaView s = view.saga("s1").orElseThrow();
        assertThat(s.status()).isEqualTo("COMPENSATED");
        assertThat(s.step()).isEqualTo("HOLD_TOUR");
        assertThat(s.retryPolicy()).isEqualTo("SAFE");
        assertThat(view.booking("BK-1").orElseThrow().outcome()).isEqualTo("ROLLED_BACK");
    }

    @Test
    void retryPolicyFollowsTheOrchestratorsRules() {
        view.apply(progress("running", "BK-1", 1, "HOLD_HOTEL", "STARTED", "RUNNING", 1));
        view.apply(outcome("failed", "BK-2", "MANUAL_REVIEW", 2));
        view.apply(outcome("rejected", "BK-3", "REJECTED", 3));
        view.apply(outcome("done", "BK-4", "REBOOKED", 4));

        assertThat(view.saga("running").orElseThrow().retryPolicy()).isEqualTo("NOT_RETRYABLE");
        assertThat(view.saga("failed").orElseThrow().retryPolicy()).isEqualTo("NEEDS_REVIEW");
        assertThat(view.saga("failed").orElseThrow().failedStep()).isEqualTo("HOLD_TOUR");
        assertThat(view.saga("rejected").orElseThrow().retryPolicy()).isEqualTo("SAFE");
        assertThat(view.saga("done").orElseThrow().retryPolicy()).isEqualTo("NOT_RETRYABLE");
    }

    @Test
    void aRetrySupersedesTheSagaItReplacesAndBothAreReported() {
        view.apply(progress("s1", "BK-1", 1, "HOLD_TOUR", "FAILED", "COMPENSATING", 10));
        view.apply(outcome("s1", "BK-1", "ROLLED_BACK", 20));
        Changes retry = view.apply(progress("s2", "BK-1", 1, "FIND_ALTERNATIVES", "STARTED", "RUNNING", 60));

        assertThat(retry.sagas()).containsExactlyInAnyOrder("s1", "s2");
        assertThat(view.saga("s1").orElseThrow().supersededBy()).isEqualTo("s2");
        assertThat(view.saga("s2").orElseThrow().supersededBy()).isNull();
        BookingView b = view.booking("BK-1").orElseThrow();
        assertThat(b.latestSagaId()).isEqualTo("s2");
        assertThat(b.sagaCount()).isEqualTo(2);
    }

    @Test
    void aBookingKeepsItsLatestSagasButNeverDropsOneInFlight() {
        view = new OpsView(new OpsView.Limits(100, 2, 15, Duration.ofHours(6)));
        view.apply(progress("live", "BK-1", 1, "HOLD_HOTEL", "STARTED", "RUNNING", 1));
        view.apply(outcome("old", "BK-1", "ROLLED_BACK", 2));
        Changes third = view.apply(outcome("new", "BK-1", "REBOOKED", 3));

        assertThat(view.saga("live")).isPresent();
        assertThat(view.saga("old")).isEmpty();
        assertThat(view.saga("new")).isPresent();
        assertThat(third.sagas()).contains("old");
    }

    @Test
    void aSagaDroppedByTheCapIsNotBroughtBackByItsOwnLateProgress() {
        view = new OpsView(new OpsView.Limits(100, 1, 15, Duration.ofHours(6)));
        // Replay order: the outcomes topic is read ahead of the progress topic.
        view.apply(outcome("old", "BK-1", "NO_ACTION_NEEDED", 1));
        view.apply(outcome("new", "BK-1", "REBOOKED", 2));                     // drops "old"
        Changes late = view.apply(progress("old", "BK-1", 1, "FIND_ALTERNATIVES", "STARTED", "RUNNING", 1));
        Changes lateOutcome = view.apply(outcome("old", "BK-1", "NO_ACTION_NEEDED", 1));

        assertThat(late.isEmpty()).isTrue();
        assertThat(lateOutcome.isEmpty()).isTrue();
        assertThat(view.saga("old")).isEmpty();
        assertThat(view.booking("BK-1").orElseThrow().sagaCount()).isEqualTo(1);
    }

    @Test
    void sagasOfAnEvictedBookingStayGone() {
        view = new OpsView(new OpsView.Limits(1, 5, 15, Duration.ofHours(6)));
        view.apply(outcome("s-old", "BK-OLD", "REBOOKED", 1));
        view.apply(outcome("s-new", "BK-NEW", "REBOOKED", 2));
        view.evict(at(10));

        view.apply(progress("s-old", "BK-OLD", 3, "CONFIRM_ALL", "SUCCEEDED", "COMPLETED", 1));

        assertThat(view.saga("s-old")).isEmpty();
        assertThat(view.booking("BK-OLD")).isEmpty();
    }

    @Test
    void theTimelineIsBounded() {
        view = new OpsView(new OpsView.Limits(100, 5, 3, Duration.ofHours(6)));
        for (int i = 1; i <= 6; i++) {
            view.apply(progress("s1", "BK-1", i, "HOLD_HOTEL", "STARTED", "RUNNING", i));
        }
        assertThat(view.saga("s1").orElseThrow().timeline()).extracting(Views.ProgressEntry::sequence)
                .containsExactly(4L, 5L, 6L);
    }

    @Test
    void aMessageAttachesToTheSagaAndTheBooking() {
        view.apply(outcome("s1", "BK-1", "REBOOKED", 10));
        Changes changes = view.apply(message("m1", "s1", "BK-1", 12));

        assertThat(changes.sagas()).containsExactly("s1");
        assertThat(changes.bookings()).containsExactly("BK-1");
        assertThat(view.saga("s1").orElseThrow().messageId()).isEqualTo("m1");
        assertThat(view.booking("BK-1").orElseThrow().latestMessage().headline()).isEqualTo("BK-1 rebooked");
    }

    @Test
    void endedDisruptionsAreEvictedAfterTheRetention() {
        view.apply(alert("e1", FCO, "HIGH", 0));          // window ends at +2h
        assertThat(view.evict(at(0).plus(Duration.ofHours(7))).isEmpty()).isTrue();

        Changes evicted = view.evict(at(0).plus(Duration.ofHours(8).plusSeconds(1)));

        assertThat(evicted.disruptions()).containsExactly(FCO);
        assertThat(view.disruption(FCO)).isEmpty();
    }

    @Test
    void overTheCapTheOldestFinishedBookingsGoFirstAndLiveOnesStay() {
        view = new OpsView(new OpsView.Limits(2, 5, 15, Duration.ofHours(6)));
        view.apply(progress("live", "BK-LIVE", 1, "HOLD_HOTEL", "STARTED", "RUNNING", 1));
        view.apply(outcome("s-old", "BK-OLD", "REBOOKED", 2));
        view.apply(outcome("s-new", "BK-NEW", "REBOOKED", 3));

        Changes evicted = view.evict(at(10));

        assertThat(evicted.bookings()).containsExactly("BK-OLD");
        assertThat(evicted.sagas()).containsExactly("s-old");
        assertThat(view.counts()).containsEntry("bookings", 2).containsEntry("sagas", 2);
        assertThat(view.booking("BK-LIVE")).isPresent();
    }

    @Test
    void listsAreMostRecentFirst() {
        view.apply(impact("BK-1", FCO, 1));
        view.apply(impact("BK-2", FCO, 5));
        view.apply(alert("e1", "LOC:BCN", "HIGH", 1));
        view.apply(alert("e2", FCO, "HIGH", 9));

        assertThat(view.bookings()).extracting(BookingView::bookingId).containsExactly("BK-2", "BK-1");
        assertThat(view.disruptions()).extracting(Views.DisruptionView::key).containsExactly(FCO, "LOC:BCN");
    }
}
