package com.trippulse.ingestion.application.port.out;

import com.trippulse.domain.booking.Booking;

import java.util.List;

/** Publishes booking state to bookings.itinerary. Used by the demo seeder. */
public interface BookingPublisher {

    /** Publishes all bookings and blocks until every one is acknowledged. */
    void publishAll(List<Booking> bookings);
}
