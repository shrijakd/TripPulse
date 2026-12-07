package com.trippulse.domain.booking;

import com.trippulse.domain.Fixtures;
import com.trippulse.domain.shared.BookingId;
import com.trippulse.domain.shared.CustomerId;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.domain.shared.ItemId;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class BookingTest {

    private static final Customer CUSTOMER = new Customer(CustomerId.of("CU-1"), "Ada", null);

    @Test
    void sortsItemsChronologically() {
        List<ItineraryItem> shuffled = new ArrayList<>(Fixtures.romeTripItems());
        Collections.reverse(shuffled);

        Booking booking = new Booking(BookingId.of("BK-1"), CUSTOMER, BookingStatus.CONFIRMED, shuffled, 1);

        assertThat(booking.items()).extracting(i -> i.id().value())
                .containsExactly("F1", "C1", "H1", "T1", "G1", "F2");
    }

    @Test
    void rejectsEmptyItinerary() {
        assertThatIllegalArgumentException().isThrownBy(
                () -> new Booking(BookingId.of("BK-1"), CUSTOMER, BookingStatus.CONFIRMED, List.of(), 1));
    }

    @Test
    void rejectsDuplicateItemIds() {
        List<ItineraryItem> items = List.of(Fixtures.outboundFlight(), Fixtures.outboundFlight());
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Booking(BookingId.of("BK-1"), CUSTOMER, BookingStatus.CONFIRMED, items, 1))
                .withMessageContaining("duplicate item id F1");
    }

    @Test
    void itemsAreImmutable() {
        Booking booking = Fixtures.romeTrip();
        assertThat(booking.items()).isUnmodifiable();
    }

    @Test
    void indexesEveryKeyAFlightCanBeHitThrough() {
        assertThat(Fixtures.outboundFlight().impactKeys()).extracting(ImpactKey::value)
                .containsExactlyInAnyOrder("FLT:BA0117:2026-12-07", "LOC:LHR", "LOC:FCO", "SUP:BA");
    }

    @Test
    void bookingImpactKeysAreTheUnionOfItemKeys() {
        assertThat(Fixtures.romeTrip().impactKeys()).extracting(ImpactKey::value)
                .contains("FLT:BA0117:2026-12-07", "FLT:AZ0204:2026-12-10", "LOC:FCO", "SUP:TOUR-ROMA-1")
                .doesNotHaveDuplicates();
    }

    @Test
    void cancelledAndCompletedBookingsAreInactive() {
        assertThat(Fixtures.romeTrip(BookingStatus.CANCELLED).isActive()).isFalse();
        assertThat(Fixtures.romeTrip(BookingStatus.COMPLETED).isActive()).isFalse();
        assertThat(Fixtures.romeTrip(BookingStatus.REBOOKED).isActive()).isTrue();
    }

    @Test
    void customerLanguageDefaultsToEnglish() {
        assertThat(CUSTOMER.preferredLanguage()).isEqualTo("en");
    }

    @Test
    void findsItemById() {
        assertThat(Fixtures.romeTrip().item(ItemId.of("T1"))).get().isInstanceOf(TourSlot.class);
        assertThat(Fixtures.romeTrip().item(ItemId.of("nope"))).isEmpty();
    }
}
