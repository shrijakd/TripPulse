package com.trippulse.supplier.domain;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;

/**
 * One bookable alternative: a supplier, a place and a time window.
 *
 * <p><b>The offer id describes the offer.</b> It encodes type, supplier, location and window, so a
 * hold request can name an offer this instance never listed (another replica did, or this one
 * restarted) and the inventory can still check it. No shared offer cache is needed.
 */
public record Offer(String offerId, SupplierType type, String supplierId, String name, String locationCode,
                    Instant start, Instant end) {

    private static final String PREFIX = "OFR_";
    private static final char SEP = '|';

    public Offer {
        Objects.requireNonNull(type, "type");
        requireText(supplierId, "supplierId");
        requireText(locationCode, "locationCode");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (!end.isAfter(start)) {
            throw new IllegalArgumentException("offer end " + end + " must be after start " + start);
        }
        if (supplierId.indexOf(SEP) >= 0 || locationCode.indexOf(SEP) >= 0) {
            throw new IllegalArgumentException("supplierId and locationCode must not contain '|'");
        }
        name = name == null || name.isBlank() ? supplierId : name;
        String expected = idOf(type, supplierId, locationCode, start, end);
        if (offerId == null) {
            offerId = expected;
        } else if (!offerId.equals(expected)) {
            throw new IllegalArgumentException("offerId does not match the offer it names");
        }
    }

    public static Offer of(SupplierType type, String supplierId, String name, String locationCode,
                           Instant start, Instant end) {
        return new Offer(null, type, supplierId, name, locationCode, start, end);
    }

    /** What an offer id says, without the display name (the catalog supplies that). */
    public record Key(SupplierType type, String supplierId, String locationCode, Instant start, Instant end) {
    }

    /** Decodes an id produced by this class. Anything else is rejected as malformed. */
    public static Key decode(String offerId) {
        if (offerId == null || !offerId.startsWith(PREFIX)) {
            throw new IllegalArgumentException("malformed offer id");
        }
        try {
            String raw = new String(Base64.getUrlDecoder().decode(offerId.substring(PREFIX.length())), StandardCharsets.UTF_8);
            String[] parts = raw.split("\\|", -1);
            if (parts.length != 5 || parts[0].length() != 1) {
                throw new IllegalArgumentException("malformed offer id");
            }
            return new Key(SupplierType.fromCode(parts[0].charAt(0)), parts[1], parts[2],
                    Instant.ofEpochSecond(Long.parseLong(parts[3])), Instant.ofEpochSecond(Long.parseLong(parts[4])));
        } catch (IllegalArgumentException e) {
            // Base64 and number parsing errors are IllegalArgumentExceptions too: one message for all.
            throw new IllegalArgumentException("malformed offer id", e);
        }
    }

    private static String idOf(SupplierType type, String supplierId, String locationCode, Instant start, Instant end) {
        String raw = "" + type.code() + SEP + supplierId + SEP + locationCode + SEP + start.getEpochSecond() + SEP + end.getEpochSecond();
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
