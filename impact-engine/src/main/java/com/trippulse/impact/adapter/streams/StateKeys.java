package com.trippulse.impact.adapter.streams;

import com.trippulse.domain.disruption.DisruptionType;

/**
 * Composite state-store keys, both led by the impact key so that one prefix scan finds
 * everything filed under it:
 * <pre>
 *   booking index   LOC:FCO \0 BK-00042           -> BookingItinerary
 *   alert episodes  LOC:FCO \0 AIRPORT_CLOSURE    -> EpisodeState
 * </pre>
 * The separator is NUL: impact keys and booking ids can contain any printable character
 * (a supplier id may contain '|'), so only a non-printable separator keeps prefixes unambiguous.
 */
final class StateKeys {

    static final char SEPARATOR = '\u0000';

    private StateKeys() {
    }

    static String indexKey(String impactKey, String bookingId) {
        return impactKey + SEPARATOR + bookingId;
    }

    static String episodeKey(String impactKey, DisruptionType type) {
        return impactKey + SEPARATOR + type.name();
    }

    /** Prefix that matches every index and episode key filed under {@code impactKey}. */
    static String prefix(String impactKey) {
        return impactKey + SEPARATOR;
    }

    static String impactKeyOf(String compositeKey) {
        int at = compositeKey.indexOf(SEPARATOR);
        if (at < 0) {
            throw new IllegalArgumentException("not a composite key: " + compositeKey);
        }
        return compositeKey.substring(0, at);
    }

    static String suffixOf(String compositeKey) {
        return compositeKey.substring(compositeKey.indexOf(SEPARATOR) + 1);
    }
}
