package com.trippulse.ingestion.adapter.out.kafka;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.booking.BookingStatus;
import com.trippulse.avro.booking.ItineraryItem;
import com.trippulse.avro.common.CustomerRef;
import com.trippulse.avro.common.ItemType;
import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.booking.FlightSegment;

import java.time.Instant;

final class BookingAvroMapper {

    private BookingAvroMapper() {
    }

    static BookingItinerary toAvro(Booking booking, Instant updatedAt) {
        return BookingItinerary.newBuilder()
                .setBookingId(booking.id().value())
                .setVersion(booking.version())
                .setStatus(BookingStatus.valueOf(booking.status().name()))
                .setCustomer(CustomerRef.newBuilder()
                        .setCustomerId(booking.customer().id().value())
                        .setDisplayName(booking.customer().displayName())
                        .setPreferredLanguage(booking.customer().preferredLanguage())
                        .build())
                .setItems(booking.items().stream().map(BookingAvroMapper::item).toList())
                .setUpdatedAt(updatedAt)
                .build();
    }

    private static ItineraryItem item(com.trippulse.domain.booking.ItineraryItem item) {
        ItineraryItem.Builder b = ItineraryItem.newBuilder()
                .setItemId(item.id().value())
                .setItemType(ItemType.valueOf(item.type().name()))
                .setSupplierId(item.supplierId().value())
                .setName(item.name())
                .setLocationCode(item.location().value())
                .setWindow(DisruptionAvroMapper.window(item.window()))
                .setSupplierReference(item.supplierReference());
        if (item instanceof FlightSegment f) {
            b.setDestinationCode(f.destination().value()).setFlightNumber(f.flightNumber().value());
        }
        return b.build();
    }
}
