package com.trippulse.domain.disruption;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.shared.ScopeType;

import java.util.EnumSet;
import java.util.Set;

/**
 * The kinds of disruption TripPulse reacts to, the scope each must be attached to, and which item
 * types it can hit directly.
 *
 * <p>The applicability set compensates for coarse location keys: an airport closure keyed
 * {@code LOC:FCO} must hit flights, not the hotel in the same metro area. Items it does not hit
 * directly can still be hit indirectly (knock-on) when a flight slips.
 */
public enum DisruptionType {
    FLIGHT_DELAY(ScopeType.FLIGHT, EnumSet.of(ItemType.FLIGHT)),
    FLIGHT_CANCELLATION(ScopeType.FLIGHT, EnumSet.of(ItemType.FLIGHT)),
    SEVERE_WEATHER(ScopeType.LOCATION,
            EnumSet.of(ItemType.FLIGHT, ItemType.TOUR, ItemType.GUIDE, ItemType.COACH)),
    AIRPORT_CLOSURE(ScopeType.LOCATION, EnumSet.of(ItemType.FLIGHT)),
    SUPPLIER_CLOSURE(ScopeType.SUPPLIER, EnumSet.allOf(ItemType.class));

    private final ScopeType requiredScope;
    private final Set<ItemType> directlyAffects;

    DisruptionType(ScopeType requiredScope, Set<ItemType> directlyAffects) {
        this.requiredScope = requiredScope;
        this.directlyAffects = directlyAffects;
    }

    public ScopeType requiredScope() {
        return requiredScope;
    }

    public boolean canDirectlyAffect(ItemType itemType) {
        return directlyAffects.contains(itemType);
    }
}
