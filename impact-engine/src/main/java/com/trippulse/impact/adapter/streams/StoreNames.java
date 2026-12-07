package com.trippulse.impact.adapter.streams;

/**
 * State store names. They are also part of the changelog topic names
 * ({@code impact-engine-<store>-changelog}), so renaming one discards its state.
 */
public final class StoreNames {

    /** bookingId -> version and impact keys currently indexed. Detects stale updates and removed keys. */
    public static final String BOOKING_VERSIONS = "booking-versions";

    /** impactKey + bookingId -> latest BookingItinerary. Co-partitioned with disruptions.raw. */
    public static final String BOOKING_INDEX = "booking-index";

    /** impactKey + disruption type -> open or in-effect alert episode. */
    public static final String ALERT_EPISODES = "alert-episodes";

    /** Internal repartition topic carrying index updates, keyed impactKey + bookingId. */
    public static final String BOOKING_INDEX_REPARTITION = "booking-index";

    private StoreNames() {
    }
}
