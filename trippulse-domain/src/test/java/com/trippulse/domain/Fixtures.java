package com.trippulse.domain;

import com.trippulse.domain.booking.Booking;
import com.trippulse.domain.booking.BookingStatus;
import com.trippulse.domain.booking.CoachTransfer;
import com.trippulse.domain.booking.Customer;
import com.trippulse.domain.booking.FlightSegment;
import com.trippulse.domain.booking.GuideAssignment;
import com.trippulse.domain.booking.HotelStay;
import com.trippulse.domain.booking.ItineraryItem;
import com.trippulse.domain.booking.TourSlot;
import com.trippulse.domain.disruption.AlertLevel;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.shared.BookingId;
import com.trippulse.domain.shared.CustomerId;
import com.trippulse.domain.shared.DisruptionId;
import com.trippulse.domain.shared.FlightNumber;
import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.domain.shared.ItemId;
import com.trippulse.domain.shared.LocationCode;
import com.trippulse.domain.shared.SupplierId;
import com.trippulse.domain.shared.TimeWindow;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * A realistic London to Rome trip used across domain tests (all times UTC, 7 Dec 2026):
 *
 * <pre>
 *   F1  BA0117 LHR-FCO   07 Dec 10:00-12:30
 *   C1  coach FCO        07 Dec 13:00-14:00
 *   H1  hotel FCO        07 Dec 15:00 - 10 Dec 11:00
 *   T1  tour FCO         07 Dec 16:00-18:00
 *   G1  guide FCO        08 Dec 09:00-17:00
 *   F2  AZ0204 FCO-LHR   10 Dec 14:00-16:30
 * </pre>
 */
public final class Fixtures {

    public static final LocalDate DAY = LocalDate.of(2026, 12, 7);
    public static final Instant NOW = at(DAY, 6, 0);

    public static final LocationCode LHR = LocationCode.of("LHR");
    public static final LocationCode FCO = LocationCode.of("FCO");
    public static final FlightNumber BA117 = FlightNumber.of("BA117");
    public static final SupplierId TOUR_OPERATOR = SupplierId.of("TOUR-ROMA-1");

    private Fixtures() {
    }

    public static Instant at(LocalDate day, int hour, int minute) {
        return day.atTime(hour, minute).toInstant(java.time.ZoneOffset.UTC);
    }

    public static Instant at(int dayOfMonth, int hour, int minute) {
        return at(LocalDate.of(2026, 12, dayOfMonth), hour, minute);
    }

    public static TimeWindow window(int day1, int h1, int m1, int day2, int h2, int m2) {
        return TimeWindow.of(at(day1, h1, m1), at(day2, h2, m2));
    }

    public static FlightSegment outboundFlight() {
        return new FlightSegment(ItemId.of("F1"), SupplierId.of("BA"), BA117, LHR, FCO,
                window(7, 10, 0, 7, 12, 30), "BA-PNR-1");
    }

    public static List<ItineraryItem> romeTripItems() {
        return List.of(
                outboundFlight(),
                new CoachTransfer(ItemId.of("C1"), SupplierId.of("COACH-ROMA"), "Airport transfer", FCO,
                        window(7, 13, 0, 7, 14, 0), "CO-1"),
                new HotelStay(ItemId.of("H1"), SupplierId.of("HTL-ROMA-01"), "Hotel Colosseo", FCO,
                        window(7, 15, 0, 10, 11, 0), "HT-1"),
                new TourSlot(ItemId.of("T1"), TOUR_OPERATOR, "Colosseum Underground", FCO,
                        window(7, 16, 0, 7, 18, 0), "TR-1"),
                new GuideAssignment(ItemId.of("G1"), SupplierId.of("GUIDE-ROMA"), "Vatican guide", FCO,
                        window(8, 9, 0, 8, 17, 0), "GD-1"),
                new FlightSegment(ItemId.of("F2"), SupplierId.of("AZ"), FlightNumber.of("AZ204"), FCO, LHR,
                        window(10, 14, 0, 10, 16, 30), "AZ-PNR-1"));
    }

    public static Booking romeTrip() {
        return romeTrip(BookingStatus.CONFIRMED);
    }

    public static Booking romeTrip(BookingStatus status) {
        return new Booking(BookingId.of("BK-1"), new Customer(CustomerId.of("CU-1"), "Ada Lovelace", "en"),
                status, romeTripItems(), 1);
    }

    public static Disruption flightDelay(int minutes) {
        return new Disruption(DisruptionId.of("D-delay-" + minutes), "feed-1", DisruptionType.FLIGHT_DELAY,
                DisruptionSource.FLIGHT_STATUS_FEED, ImpactKey.flight(BA117, DAY), AlertLevel.HIGH,
                TimeWindow.of(at(7, 10, 0), Duration.ofMinutes(minutes)), Duration.ofMinutes(minutes),
                "BA117 delayed", NOW);
    }

    public static Disruption flightCancellation() {
        return new Disruption(DisruptionId.of("D-cancel"), "feed-2", DisruptionType.FLIGHT_CANCELLATION,
                DisruptionSource.FLIGHT_STATUS_FEED, ImpactKey.flight(BA117, DAY), AlertLevel.CRITICAL,
                window(7, 10, 0, 7, 23, 59), null, "BA117 cancelled", NOW);
    }

    public static Disruption locationEvent(DisruptionType type, LocationCode where, TimeWindow when) {
        return new Disruption(DisruptionId.of("D-" + type + "-" + where), "feed-3", type,
                DisruptionSource.WEATHER_FEED, ImpactKey.location(where), AlertLevel.HIGH, when, null,
                type + " at " + where, NOW);
    }

    public static Disruption supplierClosure(SupplierId supplier, TimeWindow when) {
        return new Disruption(DisruptionId.of("D-sup-" + supplier), "feed-4", DisruptionType.SUPPLIER_CLOSURE,
                DisruptionSource.SUPPLIER_FEED, ImpactKey.supplier(supplier), AlertLevel.MODERATE, when, null,
                supplier + " closed", NOW);
    }
}
