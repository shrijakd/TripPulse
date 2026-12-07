package com.trippulse.impact.adapter.avro;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.booking.BookingStatus;
import com.trippulse.avro.common.ItemType;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.disruption.DisruptionSource;
import com.trippulse.avro.disruption.ImpactScope;
import com.trippulse.avro.disruption.ScopeType;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.contracts.SampleEvents;
import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.booking.FlightSegment;
import com.trippulse.domain.booking.TourSlot;
import com.trippulse.domain.disruption.AlertLevel;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.impact.ImpactAnalyzer;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.impact.application.BookingImpact;
import com.trippulse.impact.domain.AlertEpisode;
import com.trippulse.impact.domain.DeduplicationPolicy;
import com.trippulse.impact.domain.ImpactIds;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.trippulse.impact.TestData.T0;
import static com.trippulse.impact.TestData.item;
import static com.trippulse.impact.TestData.romeTrip;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AvroMappingTest {

    @Test
    void mapsTheSharedSampleDisruption() {
        Disruption d = AvroMapping.toDomain(SampleEvents.flightDelay());

        assertThat(d.id().value()).isEqualTo("8a1f4f8e-2b0c-4b8f-9a53-6d3f0b6f2c11");
        assertThat(d.type()).isEqualTo(DisruptionType.FLIGHT_DELAY);
        assertThat(d.scope()).isEqualTo(ImpactKey.parse("FLT:BA0117:2026-12-07"));
        assertThat(d.level()).isEqualTo(AlertLevel.HIGH);
        assertThat(d.delay()).isEqualTo(Duration.ofMinutes(180));
        assertThat(d.window().start()).isEqualTo(SampleEvents.T0);
    }

    @Test
    void mapsTheSharedSampleBooking() {
        Booking b = AvroMapping.toDomain(SampleEvents.romeTrip());

        assertThat(b.id().value()).isEqualTo("BK-1");
        assertThat(b.version()).isEqualTo(3);
        assertThat(b.items()).hasSize(2);
        assertThat(b.items().get(0)).isInstanceOfSatisfying(FlightSegment.class, f -> {
            assertThat(f.flightNumber().value()).isEqualTo("BA0117");
            assertThat(f.destination().value()).isEqualTo("FCO");
        });
        assertThat(b.items().get(1)).isInstanceOf(TourSlot.class);
        assertThat(b.impactKeys()).contains(ImpactKey.parse("FLT:BA0117:2026-12-07"));
    }

    @Test
    void rejectsSymbolsTheDomainDoesNotKnow() {
        DisruptionEvent unknownType = DisruptionEvent.newBuilder(SampleEvents.flightDelay())
                .setType(com.trippulse.avro.common.DisruptionType.UNKNOWN).build();
        DisruptionEvent unknownSource = DisruptionEvent.newBuilder(SampleEvents.flightDelay())
                .setSource(DisruptionSource.UNKNOWN).build();

        assertThatThrownBy(() -> AvroMapping.toDomain(unknownType))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("unsupported disruption type UNKNOWN");
        assertThatThrownBy(() -> AvroMapping.toDomain(unknownSource))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("unsupported disruption source UNKNOWN");
    }

    @Test
    void rejectsAScopeThatDoesNotFitTheType() {
        DisruptionEvent delayOnAnAirport = DisruptionEvent.newBuilder(SampleEvents.flightDelay())
                .setScope(ImpactScope.newBuilder().setScopeType(ScopeType.LOCATION).setKey("LOC:FCO").build()).build();

        assertThatThrownBy(() -> AvroMapping.toDomain(delayOnAnAirport)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void skipsItemKindsItDoesNotKnowButKeepsTheRestOfTheTrip() {
        BookingItinerary trip = romeTrip("BK-7", 1);
        var items = new ArrayList<>(trip.getItems());
        items.add(item("X1", ItemType.UNKNOWN, "RAIL-1", "Train", "FCO", T0, Duration.ofHours(1)));

        Booking b = AvroMapping.toDomain(BookingItinerary.newBuilder(trip).setItems(items).build());

        assertThat(b.items()).hasSize(4);
    }

    @Test
    void flightWithoutFlightNumberIsInvalid() {
        BookingItinerary trip = romeTrip("BK-8", 1);
        var items = new ArrayList<>(trip.getItems());
        items.set(0, com.trippulse.avro.booking.ItineraryItem.newBuilder(items.get(0)).setFlightNumber(null).build());

        assertThatThrownBy(() -> AvroMapping.toDomain(BookingItinerary.newBuilder(trip).setItems(items).build()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("has no flightNumber");
    }

    @Test
    void mapsAnImpactToTheWireFormat() {
        Disruption delay = AvroMapping.toDomain(SampleEvents.flightDelay());
        AlertEpisode episode = new DeduplicationPolicy(Duration.ofMinutes(30), Duration.ofMinutes(30), Duration.ofMinutes(30))
                .decide(Optional.empty(), delay, SampleEvents.flightDelay().getIngestedAt()).episode();
        Booking booking = AvroMapping.toDomain(SampleEvents.romeTrip());
        var assessment = new ImpactAnalyzer().assess(delay, booking, SampleEvents.T0.minusSeconds(3600)).orElseThrow();
        String impactId = ImpactIds.of(episode, booking.id(), booking.version());

        ImpactedBooking wire = AvroMapping.toAvro(new BookingImpact(impactId, episode, booking, assessment));

        assertThat(wire.getImpactId()).isEqualTo(impactId);
        assertThat(wire.getBookingId()).isEqualTo("BK-1");
        assertThat(wire.getBookingVersion()).isEqualTo(3);
        assertThat(wire.getDisruptionId()).isEqualTo(delay.id().value());
        assertThat(wire.getImpactKey()).isEqualTo("FLT:BA0117:2026-12-07");
        assertThat(wire.getAffectedItems()).extracting(a -> a.getItemId() + ":" + a.getImpactKind())
                .containsExactly("F1:DIRECT", "T1:KNOCK_ON");
        assertThat(wire.getSeverityScore()).isEqualTo(assessment.severity().value());
        assertThat(wire.getSeverityBand().name()).isEqualTo(assessment.severity().band().name());
        assertThat(wire.getScoreFactors()).isEqualTo(assessment.severity().factors());
        assertThat(wire.getMergedAlertCount()).isEqualTo(1);
        assertThat(wire.getDisruptionIngestedAt()).isEqualTo(SampleEvents.flightDelay().getIngestedAt());
        assertThat(wire.getAssessedAt()).isEqualTo(SampleEvents.T0.minusSeconds(3600));
        // v2 enrichment for the orchestrator and the message writer
        assertThat(wire.getCustomer().getDisplayName()).isEqualTo("Ada Lovelace");
        var flight = wire.getAffectedItems().get(0);
        var tour = wire.getAffectedItems().get(1);
        assertThat(flight.getSupplierReference()).isEqualTo("BA-PNR-1");
        assertThat(flight.getAvailableFrom()).as("the airline re-accommodates flights").isNull();
        assertThat(tour.getName()).isEqualTo("Colosseum Underground");
        assertThat(tour.getSupplierId()).isEqualTo("TOUR-ROMA-1");
        assertThat(tour.getLocationCode()).isEqualTo("FCO");
        // lands T0+2h30 +3h delay, +90 min connection
        assertThat(tour.getAvailableFrom()).isEqualTo(SampleEvents.T0.plus(Duration.ofHours(7)));
    }

    @Test
    void cancelledStatusMapsToAnInactiveBooking() {
        BookingItinerary cancelled = BookingItinerary.newBuilder(romeTrip("BK-9", 2)).setStatus(BookingStatus.CANCELLED).build();

        assertThat(AvroMapping.toDomain(cancelled).isActive()).isFalse();
        assertThat(List.of(AvroMapping.toDomain(romeTrip("BK-9", 1)).isActive())).containsExactly(true);
    }
}
