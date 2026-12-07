package com.trippulse.supplier.adapter.out.simulated;

import com.trippulse.supplier.domain.Cancellation;
import com.trippulse.supplier.domain.Hold;
import com.trippulse.supplier.domain.HoldPlacement;
import com.trippulse.supplier.domain.HoldStatus;
import com.trippulse.supplier.domain.Offer;
import com.trippulse.supplier.domain.SupplierRejectedException;
import com.trippulse.supplier.domain.SupplierRejectedException.Kind;
import com.trippulse.supplier.domain.SupplierType;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * One simulated supplier's reservation book: holds, capacity per offer, confirmations and
 * cancellations. In memory, like a real supplier's state is "somewhere else"; a restart of the
 * simulator is a supplier losing its holds, which the saga survives (it re-searches).
 *
 * <p>Methods are {@code synchronized}: the book is small and every operation is a few map updates,
 * so one lock is simpler and safer than fine-grained concurrency.
 */
final class HoldBook {

    private static final Duration KEEP_FINISHED = Duration.ofHours(24);

    private final SupplierType type;
    private final Map<String, Hold> holds = new HashMap<>();
    private final Map<String, String> holdByKey = new HashMap<>();
    private final Map<String, String> holdByConfirmation = new HashMap<>();
    private final Map<String, Integer> used = new HashMap<>();
    private final Map<String, Cancellation> cancellations = new HashMap<>();

    HoldBook(SupplierType type) {
        this.type = type;
    }

    synchronized HoldPlacement place(Offer offer, int capacity, String bookingId, String idempotencyKey,
                                     Instant now, Duration ttl) {
        String existingId = holdByKey.get(idempotencyKey);
        if (existingId != null) {
            Hold existing = holds.get(existingId);
            if (!existing.offer().offerId().equals(offer.offerId())) {
                throw new SupplierRejectedException(Kind.IDEMPOTENCY_CONFLICT,
                        "Idempotency-Key was already used for a different offer");
            }
            return new HoldPlacement(existing, true);
        }
        if (used(offer.offerId()) >= capacity) {
            throw new SupplierRejectedException(Kind.OFFER_UNAVAILABLE, "no capacity left for this offer");
        }
        Hold hold = new Hold("HLD-" + UUID.randomUUID(), offer, bookingId, idempotencyKey, HoldStatus.HELD,
                now, now.plus(ttl), null, now);
        holds.put(hold.holdId(), hold);
        holdByKey.put(idempotencyKey, hold.holdId());
        used.merge(offer.offerId(), 1, Integer::sum);
        return new HoldPlacement(hold, false);
    }

    synchronized Hold confirm(String holdId, Instant now) {
        Hold hold = require(holdId);
        return switch (hold.status()) {
            case CONFIRMED -> hold;
            case HELD -> {
                if (!now.isBefore(hold.expiresAt())) {
                    store(hold, hold.withStatus(HoldStatus.EXPIRED, now));
                    throw new SupplierRejectedException(Kind.HOLD_NOT_ACTIVE, "hold " + holdId + " has expired");
                }
                String reference = "CNF-" + type.code() + "-" + holdId.substring(holdId.length() - 10).toUpperCase(Locale.ROOT);
                Hold confirmed = hold.confirmed(reference, now);
                store(hold, confirmed);
                holdByConfirmation.put(reference, holdId);
                yield confirmed;
            }
            case RELEASED, EXPIRED -> throw new SupplierRejectedException(Kind.HOLD_NOT_ACTIVE,
                    "hold " + holdId + " is " + hold.status().name().toLowerCase(Locale.ROOT));
        };
    }

    synchronized Hold release(String holdId, Instant now) {
        Hold hold = require(holdId);
        if (!hold.status().occupiesCapacity()) {
            return hold;
        }
        Hold released = hold.withStatus(HoldStatus.RELEASED, now);
        store(hold, released);
        return released;
    }

    synchronized Hold get(String holdId) {
        return require(holdId);
    }

    synchronized int used(String offerId) {
        return used.getOrDefault(offerId, 0);
    }

    /**
     * Cancels a reservation. If it is a confirmation this book issued (a saga replacing an earlier
     * saga's replacement), the capacity is returned too.
     */
    synchronized Cancellation cancel(String reference, Instant now) {
        Cancellation existing = cancellations.get(reference);
        if (existing != null) {
            return existing;
        }
        String holdId = holdByConfirmation.get(reference);
        if (holdId != null) {
            Hold hold = holds.get(holdId);
            if (hold != null && hold.status().occupiesCapacity()) {
                store(hold, hold.withStatus(HoldStatus.RELEASED, now));
            }
        }
        Cancellation cancellation = new Cancellation(type, reference, now);
        cancellations.put(reference, cancellation);
        return cancellation;
    }

    /** Expires holds past their deadline and forgets finished ones after a day. */
    synchronized int expire(Instant now) {
        int expired = 0;
        Iterator<Map.Entry<String, Hold>> it = holds.entrySet().iterator();
        while (it.hasNext()) {
            Hold hold = it.next().getValue();
            if (hold.status() == HoldStatus.HELD && !now.isBefore(hold.expiresAt())) {
                Hold next = hold.withStatus(HoldStatus.EXPIRED, now);
                used.merge(hold.offer().offerId(), -1, Integer::sum);
                holds.put(hold.holdId(), next);
                expired++;
            } else if (!hold.status().occupiesCapacity() && hold.updatedAt().plus(KEEP_FINISHED).isBefore(now)) {
                it.remove();
                holdByKey.remove(hold.idempotencyKey());
                if (hold.confirmationReference() != null) {
                    holdByConfirmation.remove(hold.confirmationReference());
                }
            }
        }
        cancellations.values().removeIf(c -> c.cancelledAt().plus(KEEP_FINISHED).isBefore(now));
        used.values().removeIf(n -> n <= 0);
        return expired;
    }

    synchronized int size() {
        return holds.size();
    }

    private void store(Hold before, Hold after) {
        holds.put(after.holdId(), after);
        if (before.status().occupiesCapacity() && !after.status().occupiesCapacity()) {
            used.merge(after.offer().offerId(), -1, Integer::sum);
        }
    }

    private Hold require(String holdId) {
        Hold hold = holdId == null ? null : holds.get(holdId);
        if (hold == null) {
            throw new SupplierRejectedException(Kind.UNKNOWN_HOLD, "no hold " + holdId);
        }
        return hold;
    }
}
