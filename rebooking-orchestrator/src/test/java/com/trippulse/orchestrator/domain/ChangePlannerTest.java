package com.trippulse.orchestrator.domain;

import com.trippulse.domain.shared.TimeWindow;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static com.trippulse.orchestrator.Fixtures.AVAILABLE;
import static com.trippulse.orchestrator.Fixtures.FLIGHT;
import static com.trippulse.orchestrator.Fixtures.HOTEL;
import static com.trippulse.orchestrator.Fixtures.TOUR;
import static com.trippulse.orchestrator.Fixtures.flightDelayed;
import static com.trippulse.orchestrator.Fixtures.knockOn;
import static org.assertj.core.api.Assertions.assertThat;

class ChangePlannerTest {

    final ChangePlanner planner = new ChangePlanner(Duration.ofHours(12), 2);

    static Candidate offer(String supplier, Instant start) {
        return new Candidate("OFR-" + supplier + start.getEpochSecond(), supplier, supplier, new TimeWindow(start, start.plus(Duration.ofHours(3))));
    }

    @Test
    void flightsAreLeftToTheAirline() {
        assertThat(planner.decide(flightDelayed(), null)).isInstanceOfSatisfying(ChangePlanner.Keep.class,
                k -> assertThat(k.change().action()).isEqualTo(ChangeAction.UNCHANGED));
    }

    @Test
    void searchesFromWhenTheTravellerIsAvailableWithinTheHorizon() {
        ChangePlanner.Search search = (ChangePlanner.Search) planner.decide(knockOn(TOUR), null);

        assertThat(search.earliestStart()).isEqualTo(AVAILABLE);
        assertThat(search.latestStart()).isEqualTo(AVAILABLE.plus(Duration.ofHours(12)));
        assertThat(search.preferredSupplierId()).isEqualTo(TOUR.supplierId());
        assertThat(search.desiredStart()).isEqualTo(TOUR.window().start());
        assertThat(search.desiredEnd()).isEqualTo(TOUR.window().end());
        assertThat(search.locationCode()).isEqualTo("FCO");
    }

    @Test
    void anItemAnEarlierSagaAlreadyCancelledOrMovedLateEnoughIsKept() {
        var cancelled = new CurrentItem(TOUR, true, "s1");
        var movedLater = new CurrentItem(new ItemSnapshot("T1", TOUR.type(), "X", "X", "FCO",
                new TimeWindow(AVAILABLE.plusSeconds(60), AVAILABLE.plusSeconds(3600)), "CNF-1"), false, "s1");

        assertThat(planner.decide(knockOn(TOUR), cancelled)).isInstanceOf(ChangePlanner.Keep.class);
        assertThat(planner.decide(knockOn(TOUR), movedLater)).isInstanceOf(ChangePlanner.Keep.class);
    }

    @Test
    void aMovedItemThatIsStillTooEarlyIsSearchedFromItsCurrentState() {
        var moved = new CurrentItem(new ItemSnapshot("T1", TOUR.type(), "TOUR-OTHER", "Other", "FCO",
                new TimeWindow(AVAILABLE.minusSeconds(600), AVAILABLE.plusSeconds(3000)), "CNF-1"), false, "s1");

        ChangePlanner.Search search = (ChangePlanner.Search) planner.decide(knockOn(TOUR), moved);

        assertThat(search.preferredSupplierId()).isEqualTo("TOUR-OTHER");
        assertThat(search.current().supplierReference()).isEqualTo("CNF-1");
    }

    @Test
    void sameSupplierFirstThenEarliestAndOnlyAsManyAsConfigured() {
        ChangePlanner.Search search = (ChangePlanner.Search) planner.decide(knockOn(TOUR), null);
        List<Candidate> offers = List.of(
                offer("OTHER", AVAILABLE),
                offer(TOUR.supplierId(), AVAILABLE.plus(Duration.ofHours(2))),
                offer(TOUR.supplierId(), AVAILABLE.plus(Duration.ofHours(1))),
                offer("EARLY", AVAILABLE.minusSeconds(1)));

        PlannedChange change = planner.plan(search, offers);

        assertThat(change.action()).isEqualTo(ChangeAction.RESCHEDULED);
        assertThat(change.candidates()).extracting(c -> c.window().start())
                .containsExactly(AVAILABLE.plus(Duration.ofHours(1)), AVAILABLE.plus(Duration.ofHours(2)));
    }

    @Test
    void onlyCompetitorsMeansReplacedAndNoOffersMeansCancelled() {
        ChangePlanner.Search search = (ChangePlanner.Search) planner.decide(knockOn(HOTEL), null);

        assertThat(planner.plan(search, List.of(offer("OTHER", AVAILABLE))).action()).isEqualTo(ChangeAction.REPLACED);
        assertThat(planner.plan(search, List.of()).action()).isEqualTo(ChangeAction.CANCELLED);
    }

    @Test
    void heldCandidateDecidesTheAction() {
        PlannedChange change = PlannedChange.move(TOUR, List.of(offer(TOUR.supplierId(), AVAILABLE), offer("OTHER", AVAILABLE)), "");

        assertThat(change.held(change.candidates().get(1), "H-1").action()).isEqualTo(ChangeAction.REPLACED);
        assertThat(change.held(change.candidates().get(1), "H-1").mustCancelOriginal()).isTrue();
        assertThat(PlannedChange.unchanged(FLIGHT, "").mustCancelOriginal()).isFalse();
    }
}
