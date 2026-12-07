package com.trippulse.ingestion.simulator;

import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.booking.FlightSegment;
import com.trippulse.domain.booking.ItemType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class BookingGeneratorTest {

    private static final Instant ANCHOR = Instant.parse("2026-12-07T08:00:00Z");
    private final BookingGenerator generator = new BookingGenerator();

    @Test
    void sameSeedAndAnchorGiveIdenticalBookings() {
        assertThat(generator.generate(50, 42, ANCHOR, 1)).isEqualTo(generator.generate(50, 42, ANCHOR, 1));
    }

    @Test
    void differentSeedsGiveDifferentTrips() {
        assertThat(generator.generate(50, 1, ANCHOR, 1)).isNotEqualTo(generator.generate(50, 2, ANCHOR, 1));
    }

    @Test
    void idsAreStableSoReseedingOverwritesTheCompactedTopic() {
        List<Booking> bookings = generator.generate(3, 99, ANCHOR, 1);

        assertThat(bookings).extracting(b -> b.id().value()).containsExactly("BK-00001", "BK-00002", "BK-00003");
        assertThat(bookings).extracting(b -> b.customer().id().value()).doesNotHaveDuplicates();
    }

    @Test
    void everyTripIsCompleteAndChronological() {
        // Booking's own constructor already enforces non-empty, unique ids and sorting.
        assertThat(generator.generate(500, 7, ANCHOR, 1)).allSatisfy(b -> {
            assertThat(b.items().getFirst()).isInstanceOf(FlightSegment.class);
            assertThat(b.items().getLast()).isInstanceOf(FlightSegment.class);
            assertThat(b.items()).extracting(i -> i.type())
                    .contains(ItemType.COACH, ItemType.HOTEL);
            FlightSegment out = (FlightSegment) b.items().getFirst();
            FlightSegment home = (FlightSegment) b.items().getLast();
            assertThat(home.origin()).isEqualTo(out.destination());
            assertThat(home.window().start()).isAfter(out.window().end());
            assertThat(b.items()).allSatisfy(i -> assertThat(i.window().start()).isAfterOrEqualTo(out.window().start()));
        });
    }

    @Test
    void mostTripsGoToRomeWhereTheStormScenarioHits() {
        long rome = generator.generate(1000, 3, ANCHOR, 1).stream()
                .filter(b -> ((FlightSegment) b.items().getFirst()).destination().value().equals("FCO"))
                .count();

        assertThat(rome).isBetween(550L, 700L);
    }

    @Test
    void rejectsSillyCounts() {
        assertThatIllegalArgumentException().isThrownBy(() -> generator.generate(0, 1, ANCHOR, 1));
        assertThatIllegalArgumentException().isThrownBy(() -> generator.generate(BookingGenerator.MAX_BOOKINGS + 1, 1, ANCHOR, 1));
    }
}
