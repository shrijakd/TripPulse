package com.trippulse.ingestion.adapter.out.kafka;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.booking.ItineraryItem;
import com.trippulse.avro.common.ItemType;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.disruption.DisruptionSource;
import com.trippulse.avro.disruption.FlightStatusDetails;
import com.trippulse.avro.disruption.ScopeType;
import com.trippulse.avro.disruption.SupplierStatusDetails;
import com.trippulse.avro.disruption.WeatherDetails;
import com.trippulse.avro.disruption.WeatherPhenomenon;
import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.ingestion.domain.feed.FeedMessage;
import com.trippulse.ingestion.domain.feed.WeatherAlert;
import com.trippulse.ingestion.domain.normalize.DisruptionNormalizer;
import com.trippulse.ingestion.domain.normalize.FeedRules;
import com.trippulse.ingestion.domain.normalize.NormalizationResult;
import com.trippulse.ingestion.domain.normalize.NormalizedDisruption;
import com.trippulse.ingestion.simulator.BookingGenerator;
import io.confluent.kafka.schemaregistry.client.MockSchemaRegistryClient;
import io.confluent.kafka.serializers.KafkaAvroDeserializer;
import io.confluent.kafka.serializers.KafkaAvroSerializer;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static com.trippulse.ingestion.FeedSamples.NOW;
import static com.trippulse.ingestion.FeedSamples.closed;
import static com.trippulse.ingestion.FeedSamples.delayed;
import static com.trippulse.ingestion.FeedSamples.storm;
import static org.assertj.core.api.Assertions.assertThat;

class AvroMapperTest {

    private static final Instant INGESTED = NOW.plusMillis(7);

    private static NormalizedDisruption normalize(FeedMessage message) {
        var result = new DisruptionNormalizer(FeedRules.DEFAULTS)
                .normalize(message, com.trippulse.domain.disruption.DisruptionSource.SIMULATOR, NOW);
        return ((NormalizationResult.Accepted) result).normalized();
    }

    @Test
    void flightDelayMapsEveryField() {
        NormalizedDisruption n = normalize(delayed("u1", Duration.ofMinutes(180)));
        DisruptionEvent e = DisruptionAvroMapper.toAvro(n, INGESTED);

        assertThat(e.getEventId()).isEqualTo(n.disruption().id().value());
        assertThat(e.getSourceEventId()).isEqualTo("u1");
        assertThat(e.getSource()).isEqualTo(DisruptionSource.SIMULATOR);
        assertThat(e.getType()).isEqualTo(com.trippulse.avro.common.DisruptionType.FLIGHT_DELAY);
        assertThat(e.getScope().getScopeType()).isEqualTo(ScopeType.FLIGHT);
        assertThat(e.getScope().getKey()).isEqualTo("FLT:BA0117:2026-12-07");
        assertThat(e.getDelayMinutes()).isEqualTo(180);
        assertThat(e.getWindow().getStart()).isEqualTo(n.disruption().window().start());
        assertThat(e.getOccurredAt()).isEqualTo(NOW);
        assertThat(e.getIngestedAt()).isEqualTo(INGESTED);
        assertThat(e.getDetails()).isInstanceOfSatisfying(FlightStatusDetails.class, d -> {
            assertThat(d.getFlightNumber()).isEqualTo("BA0117");
            assertThat(d.getDelayMinutes()).isEqualTo(180);
        });
    }

    @Test
    void weatherAndSupplierDetailsMapToTheirUnionBranches() {
        DisruptionEvent weather = DisruptionAvroMapper.toAvro(normalize(storm("w1", WeatherAlert.CapSeverity.SEVERE, true)), INGESTED);
        DisruptionEvent supplier = DisruptionAvroMapper.toAvro(normalize(closed("s1", null)), INGESTED);

        assertThat(weather.getDetails()).isInstanceOfSatisfying(WeatherDetails.class, d -> {
            assertThat(d.getPhenomenon()).isEqualTo(WeatherPhenomenon.STORM);
            assertThat(d.getWindSpeedKph()).isEqualTo(95);
        });
        assertThat(supplier.getDetails()).isInstanceOfSatisfying(SupplierStatusDetails.class, d -> {
            assertThat(d.getSupplierType()).isEqualTo(ItemType.TOUR);
            assertThat(d.getReopensAt()).isNull();
        });
    }

    @Test
    void everyDomainDisruptionTypeExistsInTheSchema() {
        for (DisruptionType type : DisruptionType.values()) {
            assertThat(com.trippulse.avro.common.DisruptionType.valueOf(type.name())).isNotNull();
        }
    }

    @Test
    void bookingMapsFlightSpecificFieldsOnlyOnFlights() {
        Booking booking = new BookingGenerator().generate(1, 7, NOW, 3).getFirst();
        BookingItinerary avro = BookingAvroMapper.toAvro(booking, NOW);

        assertThat(avro.getBookingId()).isEqualTo(booking.id().value());
        assertThat(avro.getVersion()).isEqualTo(3);
        assertThat(avro.getCustomer().getDisplayName()).isEqualTo(booking.customer().displayName());
        assertThat(avro.getItems()).hasSameSizeAs(booking.items());
        ItineraryItem outbound = avro.getItems().getFirst();
        assertThat(outbound.getItemType()).isEqualTo(ItemType.FLIGHT);
        assertThat(outbound.getFlightNumber()).isNotBlank();
        assertThat(outbound.getDestinationCode()).isNotBlank();
        assertThat(avro.getItems()).filteredOn(i -> i.getItemType() != ItemType.FLIGHT)
                .allSatisfy(i -> assertThat(i.getFlightNumber()).isNull());
    }

    @Test
    void mappedEventsSerializeThroughSchemaRegistry() {
        MockSchemaRegistryClient registry = new MockSchemaRegistryClient();
        Map<String, Object> config = Map.of("schema.registry.url", "mock://ingestion", "specific.avro.reader", true);
        var serializer = new KafkaAvroSerializer(registry, config);
        var deserializer = new KafkaAvroDeserializer(registry, config);

        DisruptionEvent event = DisruptionAvroMapper.toAvro(normalize(closed("s1", Duration.ofHours(3))), INGESTED);
        BookingItinerary booking = BookingAvroMapper.toAvro(new BookingGenerator().generate(1, 1, NOW, 1).getFirst(), NOW);

        assertThat(deserializer.deserialize("t", serializer.serialize("t", event))).isEqualTo(event);
        assertThat(deserializer.deserialize("t", serializer.serialize("t", booking))).isEqualTo(booking);
    }
}
