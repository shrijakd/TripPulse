package com.trippulse.supplier.domain;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InventoryTest {

    static final Instant TOUR_START = Instant.parse("2026-12-07T14:00:00Z");
    static final Instant TOUR_END = Instant.parse("2026-12-07T17:00:00Z");
    static final Instant NOW = Instant.parse("2026-12-07T08:00:00Z");

    final Inventory open = inventory(0);

    static Inventory inventory(int soldOutPercent) {
        return new Inventory(SupplierCatalog.demo(), soldOutPercent, Duration.ofHours(1), 12,
                Map.of(SupplierType.TOUR, 30, SupplierType.HOTEL, 50));
    }

    static AlternativesQuery tourQuery(Instant earliest, int limit) {
        return new AlternativesQuery(SupplierType.TOUR, "FCO", "TOUR-FCO-VATICAN", TOUR_START, TOUR_END,
                earliest, earliest.plus(Duration.ofHours(6)), limit);
    }

    @Test
    void preferredSupplierComesFirstThenCompetitorsEachEarliestFirst() {
        List<Offer> offers = open.search(tourQuery(Instant.parse("2026-12-07T16:20:00Z"), 50));

        assertThat(offers.getFirst().supplierId()).isEqualTo("TOUR-FCO-VATICAN");
        assertThat(offers.getFirst().name()).isEqualTo("Vatican Museums Early Access");
        // 16:20 rounds up to the next slot, and the original 3h duration is kept.
        assertThat(offers.getFirst().start()).isEqualTo(Instant.parse("2026-12-07T17:00:00Z"));
        assertThat(offers.getFirst().end()).isEqualTo(Instant.parse("2026-12-07T20:00:00Z"));
        assertThat(offers).extracting(Offer::supplierId).containsSubsequence(
                "TOUR-FCO-VATICAN", "TOUR-FCO-COLOSSEUM", "TOUR-FCO-TRASTEVERE");
        // Slots up to latestStart (22:20) only: 17..22 = 6 slots per supplier, 3 suppliers.
        assertThat(offers).hasSize(18);
        assertThat(offers).allSatisfy(o -> assertThat(o.locationCode()).isEqualTo("FCO"));
    }

    @Test
    void neverOffersASlotBeforeTheTravellerCanMakeIt() {
        Instant earliest = Instant.parse("2026-12-07T15:00:00Z");

        assertThat(open.search(tourQuery(earliest, 50))).allSatisfy(o -> assertThat(o.start()).isAfterOrEqualTo(earliest));
    }

    @Test
    void searchesAreDeterministicIncludingWhatIsSoldOut() {
        Inventory busy = inventory(40);
        AlternativesQuery q = tourQuery(Instant.parse("2026-12-07T15:00:00Z"), 50);

        List<Offer> first = busy.search(q);

        assertThat(busy.search(q)).isEqualTo(first);
        assertThat(inventory(40).search(q)).isEqualTo(first);
        assertThat(first).hasSizeLessThan(open.search(q).size());
    }

    @Test
    void everythingSoldOutMeansNoOffers() {
        assertThat(inventory(100).search(tourQuery(TOUR_START, 50))).isEmpty();
    }

    @Test
    void hotelOffersKeepTheCheckOutAndStartWhenTheTravellerArrives() {
        Instant checkIn = Instant.parse("2026-12-07T14:00:00Z");
        Instant checkOut = Instant.parse("2026-12-10T10:00:00Z");
        Instant arrival = Instant.parse("2026-12-07T23:30:00Z");
        var q = new AlternativesQuery(SupplierType.HOTEL, "FCO", "HTL-FCO-TREVI", checkIn, checkOut, arrival, null, 10);

        List<Offer> offers = open.search(q);

        assertThat(offers).extracting(Offer::supplierId)
                .containsExactly("HTL-FCO-TREVI", "HTL-FCO-COLOSSEO", "HTL-FCO-NAVONA", "HTL-FCO-AVENTINO");
        assertThat(offers).allSatisfy(o -> {
            assertThat(o.start()).isEqualTo(arrival);
            assertThat(o.end()).isEqualTo(checkOut);
        });
    }

    @Test
    void noHotelOfferWhenTheTravellerArrivesAfterCheckOut() {
        var q = new AlternativesQuery(SupplierType.HOTEL, "FCO", "HTL-FCO-TREVI", TOUR_START, TOUR_END,
                TOUR_END.plusSeconds(60), null, 10);

        assertThat(open.search(q)).isEmpty();
    }

    @Test
    void unknownDestinationsStillHaveCompetitors() {
        var q = new AlternativesQuery(SupplierType.GUIDE, "LIS", "", TOUR_START, TOUR_END, TOUR_START, TOUR_START, 10);

        assertThat(open.search(q)).extracting(Offer::supplierId).containsExactly("GUI-LIS-ALT1", "GUI-LIS-ALT2");
    }

    @Test
    void limitIsRespected() {
        assertThat(open.search(tourQuery(TOUR_START, 4))).hasSize(4);
    }

    @Test
    void resolvesAnOfferFromItsIdAlone() {
        Offer listed = open.search(tourQuery(TOUR_START, 1)).getFirst();

        assertThat(open.resolve(SupplierType.TOUR, listed.offerId(), NOW)).isEqualTo(listed);
    }

    @Test
    void resolveRejectsSoldOutStartedForeignAndMalformedOffers() {
        Offer offer = Offer.of(SupplierType.TOUR, "TOUR-FCO-VATICAN", "x", "FCO", TOUR_START, TOUR_END);

        assertRejected(() -> inventory(100).resolve(SupplierType.TOUR, offer.offerId(), NOW));
        assertRejected(() -> open.resolve(SupplierType.TOUR, offer.offerId(), TOUR_START.plus(Duration.ofHours(2))));
        assertRejected(() -> open.resolve(SupplierType.HOTEL, offer.offerId(), NOW));
        assertRejected(() -> open.resolve(SupplierType.TOUR, "OFR_garbage", NOW));
    }

    private static void assertRejected(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SupplierRejectedException.class,
                e -> assertThat(e.kind()).isEqualTo(SupplierRejectedException.Kind.OFFER_UNAVAILABLE));
    }
}
