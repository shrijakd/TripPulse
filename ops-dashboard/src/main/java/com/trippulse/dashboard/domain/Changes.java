package com.trippulse.dashboard.domain;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Which entities an update touched. Deliberately only keys: when a batch is sent, each touched key
 * is looked up in the view, and is sent as its current state if it still exists or as a removal if
 * not. A saga that changed ten times in one batch is therefore sent once, in its final state.
 */
public final class Changes {

    private final Set<String> disruptions = new LinkedHashSet<>();
    private final Set<String> bookings = new LinkedHashSet<>();
    private final Set<String> sagas = new LinkedHashSet<>();

    public static Changes none() {
        return new Changes();
    }

    public Changes disruption(String key) {
        disruptions.add(key);
        return this;
    }

    public Changes booking(String bookingId) {
        bookings.add(bookingId);
        return this;
    }

    public Changes saga(String sagaId) {
        sagas.add(sagaId);
        return this;
    }

    public Changes addAll(Changes other) {
        disruptions.addAll(other.disruptions);
        bookings.addAll(other.bookings);
        sagas.addAll(other.sagas);
        return this;
    }

    public boolean isEmpty() {
        return disruptions.isEmpty() && bookings.isEmpty() && sagas.isEmpty();
    }

    public int size() {
        return disruptions.size() + bookings.size() + sagas.size();
    }

    public void clear() {
        disruptions.clear();
        bookings.clear();
        sagas.clear();
    }

    public Set<String> disruptions() {
        return Collections.unmodifiableSet(disruptions);
    }

    public Set<String> bookings() {
        return Collections.unmodifiableSet(bookings);
    }

    public Set<String> sagas() {
        return Collections.unmodifiableSet(sagas);
    }
}
