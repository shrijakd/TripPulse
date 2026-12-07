package com.trippulse.domain.booking;

import com.trippulse.domain.shared.ImpactKey;
import com.trippulse.domain.shared.ItemId;
import com.trippulse.domain.shared.LocationCode;
import com.trippulse.domain.shared.SupplierId;
import com.trippulse.domain.shared.TimeWindow;

import java.util.Set;

/**
 * One bookable element of a trip.
 *
 * <p>A sealed hierarchy rather than a single class with a type flag: the compiler then forces every
 * {@code switch} over items (scoring, rebooking, messaging) to handle every kind, so adding a new
 * kind (say, train) cannot silently fall through a default branch.
 */
public sealed interface ItineraryItem
        permits FlightSegment, HotelStay, TourSlot, GuideAssignment, CoachTransfer {

    ItemId id();

    ItemType type();

    SupplierId supplierId();

    /** Human-readable name (hotel name, tour title ...). Facts for customer messages. */
    String name();

    /** Primary location. For flights this is the origin airport. */
    LocationCode location();

    TimeWindow window();

    /** The supplier's confirmation reference. Needed for holds, releases and compensation. */
    String supplierReference();

    /** Every key a disruption could reach this item through. */
    default Set<ImpactKey> impactKeys() {
        return Set.of(ImpactKey.location(location()), ImpactKey.supplier(supplierId()));
    }
}
