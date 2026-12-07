package com.trippulse.orchestrator.application;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.shared.TimeWindow;
import com.trippulse.orchestrator.application.port.out.SupplierGateway;
import com.trippulse.orchestrator.application.port.out.SupplierRejectedException;
import com.trippulse.orchestrator.application.port.out.SupplierRejectedException.Reason;
import com.trippulse.orchestrator.application.port.out.SupplierUnavailableException;
import com.trippulse.orchestrator.domain.Candidate;
import com.trippulse.orchestrator.domain.ChangePlanner;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A scriptable supplier world. By default every search offers the same supplier at the earliest
 * start and one competitor an hour later; everything can be held, confirmed and released.
 */
public final class FakeSupplierGateway implements SupplierGateway {

    public final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    /** Item types whose every call fails as unavailable. */
    public final Set<ItemType> down = Collections.synchronizedSet(new HashSet<>());
    /** Operations ("hold", "release", "cancel" ...) that fail as unavailable for a type. */
    public final Map<ItemType, Set<String>> downFor = Collections.synchronizedMap(new EnumMap<>(ItemType.class));
    /** Item types with no alternatives at all. */
    public final Set<ItemType> noOffers = Collections.synchronizedSet(new HashSet<>());
    /** Offer ids that are sold out when held. */
    public final Set<String> soldOut = Collections.synchronizedSet(new HashSet<>());
    /** Transient failures to inject into a type's writes (not searches) before they succeed again. */
    public final Map<ItemType, Integer> flaky = Collections.synchronizedMap(new EnumMap<>(ItemType.class));
    /** Item types whose holds turn out expired when confirmed. */
    public final Set<ItemType> expiredAtConfirm = Collections.synchronizedSet(new HashSet<>());
    private final Map<String, String> holdsByKey = new HashMap<>();
    private final Map<String, String> holdStatus = new HashMap<>();
    private int nextHold;

    public static String offerId(String supplierId, java.time.Instant start) {
        return "OFR-" + supplierId + "@" + start.getEpochSecond();
    }

    @Override
    public synchronized List<Candidate> findAlternatives(ChangePlanner.Search s, int limit) {
        check(s.type(), "search");
        calls.add("search " + s.type() + " " + s.current().itemId() + " from " + s.earliestStart());
        if (noOffers.contains(s.type())) {
            return List.of();
        }
        Duration length = s.type() == ItemType.HOTEL ? null : Duration.between(s.desiredStart(), s.desiredEnd());
        var start = s.earliestStart();
        var sameEnd = length == null ? s.desiredEnd() : start.plus(length);
        var other = start.plus(Duration.ofHours(1));
        var otherEnd = length == null ? s.desiredEnd() : other.plus(length);
        String competitor = s.type().name() + "-OTHER";
        return List.of(
                new Candidate(offerId(s.preferredSupplierId(), start), s.preferredSupplierId(), "Same " + s.type(), new TimeWindow(start, sameEnd)),
                new Candidate(offerId(competitor, other), competitor, "Other " + s.type(), new TimeWindow(other, otherEnd)));
    }

    @Override
    public synchronized String placeHold(ItemType type, String offerId, String bookingId, String idempotencyKey) {
        check(type, "hold");
        if (soldOut.contains(offerId)) {
            calls.add("sold-out " + type + " " + offerId);
            throw new SupplierRejectedException(Reason.OFFER_UNAVAILABLE, "sold out");
        }
        String existing = holdsByKey.get(idempotencyKey);
        if (existing != null) {
            calls.add("hold-replay " + type + " " + existing);
            return existing;
        }
        String holdId = "HLD-" + (++nextHold);
        holdsByKey.put(idempotencyKey, holdId);
        holdStatus.put(holdId, "HELD");
        calls.add("hold " + type + " " + offerId + " -> " + holdId);
        return holdId;
    }

    @Override
    public synchronized String confirm(ItemType type, String holdId) {
        check(type, "confirm");
        if (expiredAtConfirm.contains(type)) {
            holdStatus.put(holdId, "EXPIRED");
        }
        if (!"HELD".equals(holdStatus.get(holdId)) && !"CONFIRMED".equals(holdStatus.get(holdId))) {
            throw new SupplierRejectedException(Reason.HOLD_NOT_ACTIVE, "hold " + holdId + " not active");
        }
        holdStatus.put(holdId, "CONFIRMED");
        calls.add("confirm " + type + " " + holdId);
        return "CNF-" + holdId;
    }

    @Override
    public synchronized void release(ItemType type, String holdId) {
        check(type, "release");
        holdStatus.put(holdId, "RELEASED");
        calls.add("release " + type + " " + holdId);
    }

    @Override
    public synchronized void cancelReservation(ItemType type, String reference) {
        check(type, "cancel");
        calls.add("cancel " + type + " " + reference);
    }

    public synchronized void expire(String holdId) {
        holdStatus.put(holdId, "EXPIRED");
    }

    public List<String> callsStartingWith(String prefix) {
        synchronized (calls) {
            return calls.stream().filter(c -> c.startsWith(prefix)).toList();
        }
    }

    private void check(ItemType type, String operation) {
        if (down.contains(type) || downFor.getOrDefault(type, Set.of()).contains(operation)) {
            calls.add("unavailable " + operation + " " + type);
            throw new SupplierUnavailableException(type + " suppliers unavailable", Duration.ofMillis(100), null);
        }
        Integer remaining = flaky.get(type);
        if (!"search".equals(operation) && remaining != null && remaining > 0) {
            flaky.put(type, remaining - 1);
            calls.add("unavailable " + operation + " " + type);
            throw new SupplierUnavailableException(type + " blip", Duration.ofMillis(100), null);
        }
    }
}
