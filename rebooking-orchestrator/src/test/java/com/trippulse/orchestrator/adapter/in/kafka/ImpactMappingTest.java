package com.trippulse.orchestrator.adapter.in.kafka;

import com.trippulse.avro.common.CustomerRef;
import com.trippulse.avro.common.DisruptionType;
import com.trippulse.avro.common.ItemType;
import com.trippulse.avro.impact.AffectedItem;
import com.trippulse.avro.impact.ImpactKind;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.contracts.SampleEvents;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImpactMappingTest {

    static ImpactedBooking v2() {
        ImpactedBooking b = SampleEvents.impactedRomeTrip();
        List<AffectedItem> items = new ArrayList<>(b.getAffectedItems());
        AffectedItem tour = AffectedItem.newBuilder(items.get(1))
                .setSupplierId("TOUR-FCO-VATICAN").setName("Vatican").setLocationCode("FCO").setSupplierReference("TR-1")
                .setAvailableFrom(SampleEvents.T0.plus(Duration.ofHours(7))).build();
        items.set(1, tour);
        items.add(AffectedItem.newBuilder(tour).setItemId("X1").setItemType(ItemType.UNKNOWN).build());
        return ImpactedBooking.newBuilder(b).setAffectedItems(items)
                .setCustomer(new CustomerRef("C-1", "Ada Lovelace", "it")).build();
    }

    @Test
    void mapsTheV2FieldsTheSagaNeeds() {
        var request = ImpactMapping.toRequest(v2(), "episode-9", null);

        assertThat(request.impactId()).isEqualTo("imp-5d1c0c9a");
        assertThat(request.correlationId()).isEqualTo("episode-9");
        assertThat(request.customer().preferredLanguage()).isEqualTo("it");
        assertThat(request.items()).hasSize(2);
        var tour = request.items().get(1);
        assertThat(tour.item().supplierId()).isEqualTo("TOUR-FCO-VATICAN");
        assertThat(tour.item().locationCode()).isEqualTo("FCO");
        assertThat(tour.item().supplierReference()).isEqualTo("TR-1");
        assertThat(tour.availableFrom()).isEqualTo(SampleEvents.T0.plus(Duration.ofHours(7)));
        assertThat(request.items().getFirst().resumeTime()).isEmpty();
    }

    @Test
    void aV1ImpactWithoutCustomerOrCorrelationStillMaps() {
        var request = ImpactMapping.toRequest(SampleEvents.impactedRomeTrip(), null, null);

        assertThat(request.customer().displayName()).isEqualTo("Traveller");
        assertThat(request.correlationId()).isEqualTo(request.impactId());
        assertThat(request.items().get(1).item().supplierId()).isEmpty();
    }

    @Test
    void anUnknownDisruptionTypeIsRejected() {
        ImpactedBooking unknown = ImpactedBooking.newBuilder(v2()).setDisruptionType(DisruptionType.UNKNOWN).build();

        assertThatThrownBy(() -> ImpactMapping.toRequest(unknown, null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void impactKindIsCarried() {
        assertThat(ImpactMapping.toRequest(v2(), null, null).items().get(1).kind().name()).isEqualTo(ImpactKind.KNOCK_ON.name());
    }

    @Test
    void aBookingChangedDuringAnOldClosureStartsTheLatencyClockAtTheBookingChange() {
        ImpactedBooking impact = v2();
        Instant bookedHoursLater = impact.getDisruptionIngestedAt().plus(Duration.ofHours(2));

        var request = ImpactMapping.toRequest(impact, null, bookedHoursLater);

        assertThat(request.triggeredAt()).isEqualTo(bookedHoursLater);
    }

    @Test
    void anAlertTriggeredImpactStartsTheLatencyClockAtIngestion() {
        ImpactedBooking impact = v2();

        assertThat(ImpactMapping.toRequest(impact, null, impact.getDisruptionIngestedAt().minusMillis(5)).triggeredAt())
                .isEqualTo(impact.getDisruptionIngestedAt());
        assertThat(ImpactMapping.toRequest(impact, null, null).triggeredAt())
                .isEqualTo(impact.getDisruptionIngestedAt());
    }
}
