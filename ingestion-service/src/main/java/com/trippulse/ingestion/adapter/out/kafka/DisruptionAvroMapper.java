package com.trippulse.ingestion.adapter.out.kafka;

import com.trippulse.avro.common.AlertLevel;
import com.trippulse.avro.common.DisruptionType;
import com.trippulse.avro.common.ItemType;
import com.trippulse.avro.common.TimeWindow;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.disruption.DisruptionSource;
import com.trippulse.avro.disruption.FlightStatusDetails;
import com.trippulse.avro.disruption.ImpactScope;
import com.trippulse.avro.disruption.ScopeType;
import com.trippulse.avro.disruption.SupplierStatusDetails;
import com.trippulse.avro.disruption.WeatherDetails;
import com.trippulse.avro.disruption.WeatherPhenomenon;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.ingestion.domain.normalize.DisruptionDetails;
import com.trippulse.ingestion.domain.normalize.NormalizedDisruption;

import java.time.Instant;

/**
 * Domain to wire format. Enum mapping is by name on purpose: if the domain gains a symbol the
 * schema lacks, {@code valueOf} fails loudly in tests instead of publishing a wrong value.
 */
final class DisruptionAvroMapper {

    private DisruptionAvroMapper() {
    }

    static DisruptionEvent toAvro(NormalizedDisruption normalized, Instant ingestedAt) {
        Disruption d = normalized.disruption();
        return DisruptionEvent.newBuilder()
                .setEventId(d.id().value())
                .setSourceEventId(d.sourceEventId())
                .setSource(DisruptionSource.valueOf(d.source().name()))
                .setType(DisruptionType.valueOf(d.type().name()))
                .setScope(ImpactScope.newBuilder()
                        .setScopeType(ScopeType.valueOf(d.scope().scopeType().name()))
                        .setKey(d.scope().value())
                        .build())
                .setAlertLevel(AlertLevel.valueOf(d.level().name()))
                .setWindow(window(d.window()))
                .setDetails(details(normalized.details()))
                .setDelayMinutes((int) d.delay().toMinutes())
                .setDescription(d.description())
                .setOccurredAt(d.occurredAt())
                .setIngestedAt(ingestedAt)
                .build();
    }

    static TimeWindow window(com.trippulse.domain.shared.TimeWindow w) {
        return TimeWindow.newBuilder().setStart(w.start()).setEnd(w.end()).build();
    }

    private static Object details(DisruptionDetails details) {
        return switch (details) {
            case DisruptionDetails.Flight f -> FlightStatusDetails.newBuilder()
                    .setFlightNumber(f.flightNumber())
                    .setOrigin(f.origin())
                    .setDestination(f.destination())
                    .setScheduledDeparture(f.scheduledDeparture())
                    .setEstimatedDeparture(f.estimatedDeparture())
                    .setDelayMinutes(f.delayMinutes())
                    .build();
            case DisruptionDetails.Weather w -> WeatherDetails.newBuilder()
                    .setPhenomenon(WeatherPhenomenon.valueOf(w.phenomenon()))
                    .setHeadline(w.headline())
                    .setWindSpeedKph(w.windSpeedKph())
                    .build();
            case DisruptionDetails.Supplier s -> SupplierStatusDetails.newBuilder()
                    .setSupplierId(s.supplierId())
                    .setSupplierType(ItemType.valueOf(s.supplierType().name()))
                    .setReason(s.reason())
                    .setReopensAt(s.reopensAt())
                    .build();
        };
    }
}
