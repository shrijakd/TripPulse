package com.trippulse.impact.adapter.streams.state;

import java.util.List;

/**
 * What the indexer remembers per booking: the version it last indexed and the impact keys it
 * filed the booking under. On the next update the difference tells it which index entries to
 * remove (an item was dropped or the booking was cancelled).
 */
public record BookingKeysState(int v, long version, List<String> impactKeys) {

    public static final int FORMAT = 1;

    public BookingKeysState {
        impactKeys = impactKeys == null ? List.of() : List.copyOf(impactKeys);
    }

    public static BookingKeysState of(long version, List<String> impactKeys) {
        return new BookingKeysState(FORMAT, version, impactKeys);
    }
}
