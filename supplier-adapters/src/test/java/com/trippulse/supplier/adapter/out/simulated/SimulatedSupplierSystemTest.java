package com.trippulse.supplier.adapter.out.simulated;

import com.trippulse.supplier.MutableClock;
import com.trippulse.supplier.application.port.in.ChaosSettings;
import com.trippulse.supplier.domain.AlternativesQuery;
import com.trippulse.supplier.domain.Hold;
import com.trippulse.supplier.domain.HoldPlacement;
import com.trippulse.supplier.domain.HoldStatus;
import com.trippulse.supplier.domain.Inventory;
import com.trippulse.supplier.domain.Offer;
import com.trippulse.supplier.domain.SupplierCatalog;
import com.trippulse.supplier.domain.SupplierRejectedException;
import com.trippulse.supplier.domain.SupplierRejectedException.Kind;
import com.trippulse.supplier.domain.SupplierType;
import com.trippulse.supplier.domain.SupplierUnavailableException;
import com.trippulse.supplier.domain.SupplierUnavailableException.Reason;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SimulatedSupplierSystemTest {

    static final Instant NOW = Instant.parse("2026-12-07T08:00:00Z");
    static final Instant START = Instant.parse("2026-12-07T14:00:00Z");
    static final Instant END = Instant.parse("2026-12-07T17:00:00Z");

    final MutableClock clock = new MutableClock(NOW);
    final ChaosControl chaos = new ChaosControl(new SplittableRandom(7)::nextDouble);
    final Inventory inventory = new Inventory(SupplierCatalog.demo(), 0, Duration.ofHours(1), 12, Map.of(SupplierType.TOUR, 2));
    final SimulatedSupplierSystem tours = new SimulatedSupplierSystem(SupplierType.TOUR, inventory, chaos, clock, Duration.ofMinutes(15));

    Offer firstOffer() {
        return tours.search(new AlternativesQuery(SupplierType.TOUR, "FCO", "TOUR-FCO-VATICAN", START, END, START, START, 1)).getFirst();
    }

    @Test
    void holdIsIdempotentOnItsKey() {
        Offer offer = firstOffer();

        HoldPlacement first = tours.placeHold(offer.offerId(), "BK-1", "saga-1:T1");
        HoldPlacement again = tours.placeHold(offer.offerId(), "BK-1", "saga-1:T1");

        assertThat(first.replayed()).isFalse();
        assertThat(again.replayed()).isTrue();
        assertThat(again.hold().holdId()).isEqualTo(first.hold().holdId());
        assertThat(tours.holdCount()).isEqualTo(1);
    }

    @Test
    void reusingAKeyForAnotherOfferIsAConflict() {
        Offer offer = firstOffer();
        Offer other = Offer.of(SupplierType.TOUR, "TOUR-FCO-COLOSSEUM", "c", "FCO", START, END);
        tours.placeHold(offer.offerId(), "BK-1", "k");

        assertKind(() -> tours.placeHold(other.offerId(), "BK-1", "k"), Kind.IDEMPOTENCY_CONFLICT);
    }

    @Test
    void capacityRunsOutAndReleasingGivesItBack() {
        Offer offer = firstOffer();
        Hold a = tours.placeHold(offer.offerId(), "BK-1", "a").hold();
        tours.placeHold(offer.offerId(), "BK-2", "b");

        assertKind(() -> tours.placeHold(offer.offerId(), "BK-3", "c"), Kind.OFFER_UNAVAILABLE);
        assertThat(tours.search(new AlternativesQuery(SupplierType.TOUR, "FCO", "TOUR-FCO-VATICAN", START, END, START, START, 5)))
                .extracting(Offer::offerId).doesNotContain(offer.offerId());

        tours.release(a.holdId());

        assertThat(tours.placeHold(offer.offerId(), "BK-3", "c").hold().status()).isEqualTo(HoldStatus.HELD);
    }

    @Test
    void confirmIssuesAReferenceAndIsIdempotent() {
        Hold hold = tours.placeHold(firstOffer().offerId(), "BK-1", "a").hold();

        Hold confirmed = tours.confirm(hold.holdId());

        assertThat(confirmed.status()).isEqualTo(HoldStatus.CONFIRMED);
        assertThat(confirmed.confirmationReference()).startsWith("CNF-T-");
        assertThat(tours.confirm(hold.holdId())).isEqualTo(confirmed);
    }

    @Test
    void anExpiredHoldCannotBeConfirmed() {
        Hold hold = tours.placeHold(firstOffer().offerId(), "BK-1", "a").hold();
        clock.advance(Duration.ofMinutes(16));

        assertKind(() -> tours.confirm(hold.holdId()), Kind.HOLD_NOT_ACTIVE);
        assertThat(tours.hold(hold.holdId()).status()).isEqualTo(HoldStatus.EXPIRED);
    }

    @Test
    void sweeperExpiresOverdueHoldsAndFreesCapacity() {
        Offer offer = firstOffer();
        tours.placeHold(offer.offerId(), "BK-1", "a");
        tours.placeHold(offer.offerId(), "BK-2", "b");
        clock.advance(Duration.ofMinutes(20));

        assertThat(tours.expireHolds()).isEqualTo(2);
        assertThat(tours.placeHold(offer.offerId(), "BK-3", "c").replayed()).isFalse();
    }

    @Test
    void releaseIsIdempotentAndAlsoCancelsAConfirmation() {
        Hold hold = tours.placeHold(firstOffer().offerId(), "BK-1", "a").hold();
        tours.confirm(hold.holdId());

        assertThat(tours.release(hold.holdId()).status()).isEqualTo(HoldStatus.RELEASED);
        assertThat(tours.release(hold.holdId()).status()).isEqualTo(HoldStatus.RELEASED);
        assertKind(() -> tours.confirm(hold.holdId()), Kind.HOLD_NOT_ACTIVE);
    }

    @Test
    void unknownHoldIsReported() {
        assertKind(() -> tours.release("HLD-nope"), Kind.UNKNOWN_HOLD);
    }

    @Test
    void cancellingAnIssuedConfirmationReturnsItsCapacity() {
        Offer offer = firstOffer();
        Hold a = tours.placeHold(offer.offerId(), "BK-1", "a").hold();
        tours.placeHold(offer.offerId(), "BK-2", "b");
        String reference = tours.confirm(a.holdId()).confirmationReference();

        var cancellation = tours.cancelReservation(reference);

        assertThat(tours.cancelReservation(reference)).isEqualTo(cancellation);
        assertThat(tours.hold(a.holdId()).status()).isEqualTo(HoldStatus.RELEASED);
        assertThat(tours.placeHold(offer.offerId(), "BK-3", "c").replayed()).isFalse();
    }

    @Test
    void outageFailsEveryCall() {
        chaos.set(SupplierType.TOUR, new ChaosSettings(true, 0, Duration.ZERO));

        assertThatThrownBy(this::firstOffer).isInstanceOfSatisfying(SupplierUnavailableException.class,
                e -> assertThat(e.reason()).isEqualTo(Reason.OUTAGE));
        assertThatThrownBy(() -> tours.cancelReservation("R1")).isInstanceOf(SupplierUnavailableException.class);
    }

    @Test
    void failureRateOneFailsEveryCallAndOtherTypesAreUnaffected() {
        chaos.set(SupplierType.TOUR, new ChaosSettings(false, 1.0, Duration.ZERO));
        var hotels = new SimulatedSupplierSystem(SupplierType.HOTEL, inventory, chaos, clock, Duration.ofMinutes(15));

        assertThatThrownBy(this::firstOffer).isInstanceOfSatisfying(SupplierUnavailableException.class,
                e -> assertThat(e.reason()).isEqualTo(Reason.TRANSIENT));
        assertThat(hotels.search(new AlternativesQuery(SupplierType.HOTEL, "FCO", "", START, END, START, null, 2))).isNotEmpty();
    }

    @Test
    void faultsCanTargetOneOperation() {
        chaos.set(SupplierType.TOUR, new ChaosSettings(true, 0, Duration.ZERO, java.util.Set.of("hold")));

        Offer offer = firstOffer();

        assertThatThrownBy(() -> tours.placeHold(offer.offerId(), "BK-1", "k")).isInstanceOf(SupplierUnavailableException.class);
        assertThat(tours.cancelReservation("R1").reference()).isEqualTo("R1");
        assertThatThrownBy(() -> new ChaosSettings(true, 0, Duration.ZERO, java.util.Set.of("teleport")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void latencyIsAdded() {
        chaos.set(SupplierType.TOUR, new ChaosSettings(false, 0, Duration.ofMillis(120)));
        long started = System.nanoTime();

        firstOffer();

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isGreaterThanOrEqualTo(Duration.ofMillis(100));
    }

    @Test
    void resetClearsAllFaults() {
        chaos.set(SupplierType.TOUR, new ChaosSettings(true, 0.5, Duration.ofMillis(5)));
        chaos.reset();

        assertThat(chaos.all()).allSatisfy((type, s) -> assertThat(s).isEqualTo(ChaosSettings.NONE));
    }

    private static void assertKind(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, Kind kind) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SupplierRejectedException.class, e -> assertThat(e.kind()).isEqualTo(kind));
    }
}
