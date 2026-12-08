package com.trippulse.dashboard.domain;

import com.trippulse.dashboard.domain.OpsEvent.DisruptionObserved;
import com.trippulse.dashboard.domain.OpsEvent.ImpactObserved;
import com.trippulse.dashboard.domain.OpsEvent.MessageGenerated;
import com.trippulse.dashboard.domain.OpsEvent.OutcomeDecided;
import com.trippulse.dashboard.domain.OpsEvent.SagaProgressed;
import com.trippulse.dashboard.domain.Views.BookingView;
import com.trippulse.dashboard.domain.Views.DisruptionView;
import com.trippulse.dashboard.domain.Views.MessageView;
import com.trippulse.dashboard.domain.Views.ProgressEntry;
import com.trippulse.dashboard.domain.Views.SagaView;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The live operations picture, folded from five topics. Pure and single-threaded: the application
 * layer serialises access to it.
 *
 * <p>The topics are read concurrently, so events of one booking can arrive in any order across
 * topics: a saga's progress before the impact that started it, an outcome before the saga's last
 * progress record. Every rule here holds in any arrival order:
 * <ul>
 *   <li>entities are created on first mention, whatever mentions them first;</li>
 *   <li>progress applies only if its sequence is newer than the last one applied (a replay or a
 *       duplicate changes nothing);</li>
 *   <li>once an outcome is known, the saga stays in its terminal status;</li>
 *   <li>alerts and impacts keep the latest by event time; alerts are counted by event id, so a
 *       redelivered alert is not counted twice.</li>
 * </ul>
 *
 * <p>Memory is bounded: disruptions are dropped a while after their window ends, each booking keeps
 * its latest few sagas, and beyond a cap the least recently updated finished bookings are dropped.
 */
public final class OpsView {

    public record Limits(int maxBookings, int sagasPerBooking, int timelineLength, Duration disruptionRetention) {

        public Limits {
            if (maxBookings < 1 || sagasPerBooking < 1 || timelineLength < 1) {
                throw new IllegalArgumentException("limits must be positive");
            }
            Objects.requireNonNull(disruptionRetention, "disruptionRetention");
        }

        public static Limits defaults() {
            return new Limits(5000, 5, 15, Duration.ofHours(6));
        }
    }

    private final Limits limits;
    private final Map<String, DisruptionState> disruptions = new HashMap<>();
    private final Map<String, Set<String>> bookingsByKey = new HashMap<>();
    private final Map<String, BookingState> bookings = new HashMap<>();
    private final Map<String, SagaState> sagas = new HashMap<>();
    /**
     * Sagas dropped to stay within the limits, remembered (boundedly) so that a late event cannot
     * bring one back. The topics are read at different speeds, so during a replay a saga's outcome
     * can arrive, and the saga be dropped, before its own progress events: without this, those
     * would re-create it as a saga stuck mid-way with no outcome.
     */
    private final Set<String> droppedSagas;

    public OpsView(Limits limits) {
        this.limits = Objects.requireNonNull(limits);
        int remember = Math.max(10_000, limits.maxBookings() * limits.sagasPerBooking() * 2);
        this.droppedSagas = java.util.Collections.newSetFromMap(new LinkedHashMap<>(1024, 0.75f, false) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > remember;
            }
        });
    }

    public Changes apply(OpsEvent event) {
        return switch (event) {
            case DisruptionObserved e -> disruption(e);
            case ImpactObserved e -> impact(e);
            case SagaProgressed e -> progress(e);
            case OutcomeDecided e -> outcome(e);
            case MessageGenerated e -> message(e);
        };
    }

    // ---------------------------------------------------------------------------------------------
    // Folding
    // ---------------------------------------------------------------------------------------------

    private Changes disruption(DisruptionObserved e) {
        DisruptionState d = disruptions.computeIfAbsent(e.key(), DisruptionState::new);
        if (!d.eventIds.add(e.eventId())) {
            return Changes.none();
        }
        if (d.lastAlertAt == null || !e.occurredAt().isBefore(d.lastAlertAt)) {
            d.scopeType = e.scopeType();
            d.type = e.type();
            d.alertLevel = e.alertLevel();
            d.windowStart = e.windowStart();
            d.windowEnd = e.windowEnd();
            d.description = e.description();
            d.places = e.places() == null ? List.of() : List.copyOf(e.places());
            d.source = e.source();
            d.lastAlertAt = e.occurredAt();
        }
        d.firstAlertAt = min(d.firstAlertAt, e.occurredAt());
        return Changes.none().disruption(e.key());
    }

    private Changes impact(ImpactObserved e) {
        Changes changes = Changes.none();
        BookingState b = bookings.computeIfAbsent(e.bookingId(), BookingState::new);
        if (b.impactedAt == null || !e.assessedAt().isBefore(b.impactedAt)) {
            b.impactKey = e.impactKey();
            b.disruptionType = e.disruptionType();
            b.severityBand = e.severityBand();
            b.severityScore = e.severityScore();
            b.affectedItems = e.affectedItems();
            b.impactedAt = e.assessedAt();
        }
        if (e.customer() != null) {
            b.customer = e.customer();
        }
        if (e.language() != null) {
            b.language = e.language();
        }
        b.touch(e.assessedAt());
        changes.booking(e.bookingId());
        if (bookingsByKey.computeIfAbsent(e.impactKey(), k -> new HashSet<>()).add(e.bookingId())
                && disruptions.containsKey(e.impactKey())) {
            changes.disruption(e.impactKey());
        }
        return changes;
    }

    private Changes progress(SagaProgressed e) {
        if (droppedSagas.contains(e.sagaId())) {
            return Changes.none();
        }
        SagaState s = sagas.computeIfAbsent(e.sagaId(), id -> new SagaState(id, e.bookingId(), e.impactId()));
        if (e.sequence() <= s.sequence) {
            return Changes.none();
        }
        s.sequence = e.sequence();
        if (s.outcome == null) {
            s.status = e.sagaStatus();
        }
        s.step = e.step();
        s.stepStatus = e.stepStatus();
        s.attempt = e.attempt();
        s.detail = e.detail();
        s.startedAt = min(s.startedAt, e.occurredAt());
        s.updatedAt = max(s.updatedAt, e.occurredAt());
        s.timeline.addLast(new ProgressEntry(e.sequence(), e.step(), e.stepStatus(), e.attempt(), e.detail(), e.occurredAt()));
        while (s.timeline.size() > limits.timelineLength()) {
            s.timeline.removeFirst();
        }
        return attach(s, e.occurredAt()).saga(s.sagaId);
    }

    private Changes outcome(OutcomeDecided e) {
        if (droppedSagas.contains(e.sagaId())) {
            return Changes.none();
        }
        SagaState s = sagas.computeIfAbsent(e.sagaId(), id -> new SagaState(id, e.bookingId(), e.impactId()));
        if (Objects.equals(s.outcome, e.outcome())) {
            return Changes.none();
        }
        s.outcome = e.outcome();
        s.status = terminalStatusOf(e.outcome());
        s.failedStep = e.failedStep();
        s.failureReason = e.failureReason();
        s.startedAt = min(s.startedAt, e.decidedAt());
        s.updatedAt = max(s.updatedAt, e.decidedAt());
        BookingState b = bookings.computeIfAbsent(e.bookingId(), BookingState::new);
        if (b.customer == null && e.customer() != null) {
            b.customer = e.customer();
        }
        return attach(s, e.decidedAt()).saga(s.sagaId);
    }

    private Changes message(MessageGenerated e) {
        Changes changes = Changes.none();
        MessageView view = new MessageView(e.messageId(), e.sagaId(), e.outcomeStatus(), e.mode(), e.fallbackReason(),
                e.language(), e.subject(), e.headline(), e.riskFlags() == null ? List.of() : List.copyOf(e.riskFlags()),
                e.generatedAt());
        SagaState s = sagas.get(e.sagaId());
        if (s != null && !e.messageId().equals(s.messageId)) {
            s.messageId = e.messageId();
            changes.saga(s.sagaId);
        }
        BookingState b = bookings.computeIfAbsent(e.bookingId(), BookingState::new);
        if (b.latestMessage == null || !e.generatedAt().isBefore(b.latestMessage.generatedAt())) {
            b.latestMessage = view;
            b.touch(e.generatedAt());
            changes.booking(b.bookingId);
        }
        return changes;
    }

    /** Links a saga to its booking and keeps only the booking's latest sagas. */
    private Changes attach(SagaState s, Instant at) {
        Changes changes = Changes.none();
        BookingState b = bookings.computeIfAbsent(s.bookingId, BookingState::new);
        b.sagas.add(s.sagaId);
        b.touch(at);
        changes.booking(b.bookingId);
        // Sagas of the same impact supersede each other: the older ones' views change too.
        sagasOf(b).stream().filter(o -> o != s && Objects.equals(o.impactId, s.impactId)).forEach(o -> changes.saga(o.sagaId));
        // Oldest finished sagas go first; one still in flight is never dropped.
        List<SagaState> ordered = sagasOf(b);
        int excess = ordered.size() - limits.sagasPerBooking();
        for (SagaState old : ordered) {
            if (excess <= 0) {
                break;
            }
            if (old != s && old.status != null && isTerminal(old.status)) {
                b.sagas.remove(old.sagaId);
                sagas.remove(old.sagaId);
                droppedSagas.add(old.sagaId);
                changes.saga(old.sagaId);
                excess--;
            }
        }
        return changes;
    }

    // ---------------------------------------------------------------------------------------------
    // Eviction
    // ---------------------------------------------------------------------------------------------

    /** Drops what is too old to show, or too much to keep. */
    public Changes evict(Instant now) {
        Changes changes = Changes.none();
        for (var it = disruptions.values().iterator(); it.hasNext(); ) {
            DisruptionState d = it.next();
            if (d.windowEnd != null && d.windowEnd.plus(limits.disruptionRetention()).isBefore(now)) {
                it.remove();
                bookingsByKey.remove(d.key);
                changes.disruption(d.key);
            }
        }
        int excess = bookings.size() - limits.maxBookings();
        if (excess > 0) {
            List<BookingState> finished = bookings.values().stream()
                    .filter(b -> sagasOf(b).stream().allMatch(s -> s.status != null && isTerminal(s.status)))
                    .sorted(Comparator.comparing(b -> b.updatedAt == null ? Instant.MIN : b.updatedAt))
                    .limit(excess)
                    .toList();
            for (BookingState b : finished) {
                bookings.remove(b.bookingId);
                changes.booking(b.bookingId);
                for (String sagaId : b.sagas) {
                    sagas.remove(sagaId);
                    droppedSagas.add(sagaId);
                    changes.saga(sagaId);
                }
                if (b.impactKey != null) {
                    Set<String> affected = bookingsByKey.get(b.impactKey);
                    if (affected != null && affected.remove(b.bookingId) && disruptions.containsKey(b.impactKey)) {
                        changes.disruption(b.impactKey);
                    }
                }
            }
        }
        return changes;
    }

    // ---------------------------------------------------------------------------------------------
    // Reading
    // ---------------------------------------------------------------------------------------------

    public Optional<DisruptionView> disruption(String key) {
        return Optional.ofNullable(disruptions.get(key)).map(this::view);
    }

    public Optional<BookingView> booking(String bookingId) {
        return Optional.ofNullable(bookings.get(bookingId)).map(this::view);
    }

    public Optional<SagaView> saga(String sagaId) {
        return Optional.ofNullable(sagas.get(sagaId)).map(this::view);
    }

    /** Most recent alert first. */
    public List<DisruptionView> disruptions() {
        return disruptions.values().stream()
                .sorted(Comparator.comparing((DisruptionState d) -> d.lastAlertAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::view).toList();
    }

    /** Most recently updated first. */
    public List<BookingView> bookings() {
        return bookings.values().stream()
                .sorted(Comparator.comparing((BookingState b) -> b.updatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::view).toList();
    }

    public List<SagaView> sagas() {
        return sagas.values().stream()
                .sorted(Comparator.comparing((SagaState s) -> s.updatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::view).toList();
    }

    public int size() {
        return disruptions.size() + bookings.size() + sagas.size();
    }

    private DisruptionView view(DisruptionState d) {
        return new DisruptionView(d.key, d.scopeType, d.type, d.alertLevel, d.windowStart, d.windowEnd, d.description,
                d.places, d.source, d.eventIds.size(), d.firstAlertAt, d.lastAlertAt,
                bookingsByKey.getOrDefault(d.key, Set.of()).size());
    }

    private BookingView view(BookingState b) {
        List<SagaState> ordered = sagasOf(b);
        SagaState latest = ordered.isEmpty() ? null : ordered.getLast();
        return new BookingView(b.bookingId, b.customer, b.language, b.impactKey, b.disruptionType, b.severityBand,
                b.severityScore, b.affectedItems, b.impactedAt,
                latest == null ? null : latest.sagaId, latest == null ? null : latest.status,
                latest == null ? null : latest.step, latest == null ? null : latest.outcome,
                ordered.size(), b.latestMessage, b.updatedAt);
    }

    private SagaView view(SagaState s) {
        String supersededBy = null;
        BookingState b = bookings.get(s.bookingId);
        if (b != null) {
            supersededBy = sagasOf(b).stream()
                    .filter(o -> o != s && Objects.equals(o.impactId, s.impactId) && startOf(o).isAfter(startOf(s)))
                    .map(o -> o.sagaId).reduce((first, second) -> second).orElse(null);
        }
        return new SagaView(s.sagaId, s.bookingId, s.impactId, s.status, s.step, s.stepStatus, s.attempt, s.detail,
                s.sequence, s.startedAt, s.updatedAt, s.outcome, s.failedStep, s.failureReason,
                retryPolicyOf(s.status), supersededBy, List.copyOf(s.timeline), s.messageId);
    }

    /** The booking's sagas that are still held, oldest first. */
    private List<SagaState> sagasOf(BookingState b) {
        List<SagaState> list = new ArrayList<>(b.sagas.size());
        for (String id : b.sagas) {
            SagaState s = sagas.get(id);
            if (s != null) {
                list.add(s);
            }
        }
        list.sort(Comparator.comparing(OpsView::startOf).thenComparing(s -> s.sagaId));
        return list;
    }

    private static Instant startOf(SagaState s) {
        return s.startedAt == null ? Instant.MIN : s.startedAt;
    }

    // ---------------------------------------------------------------------------------------------
    // Rules mirrored from the orchestrator (for display; the orchestrator enforces them)
    // ---------------------------------------------------------------------------------------------

    static String terminalStatusOf(String outcome) {
        return switch (outcome) {
            case "REBOOKED", "NO_ACTION_NEEDED" -> "COMPLETED";
            case "ROLLED_BACK" -> "COMPENSATED";
            case "MANUAL_REVIEW" -> "FAILED";
            case "REJECTED" -> "REJECTED";
            default -> "COMPLETED";
        };
    }

    static boolean isTerminal(String status) {
        return switch (status) {
            case "COMPLETED", "COMPENSATED", "FAILED", "REJECTED" -> true;
            default -> false;
        };
    }

    static String retryPolicyOf(String status) {
        if (status == null) {
            return "NOT_RETRYABLE";
        }
        return switch (status) {
            case "COMPENSATED", "REJECTED" -> "SAFE";
            case "FAILED" -> "NEEDS_REVIEW";
            default -> "NOT_RETRYABLE";
        };
    }

    private static Instant min(Instant a, Instant b) {
        return a == null ? b : b == null ? a : (a.isBefore(b) ? a : b);
    }

    private static Instant max(Instant a, Instant b) {
        return a == null ? b : b == null ? a : (a.isAfter(b) ? a : b);
    }

    // ---------------------------------------------------------------------------------------------

    private static final class DisruptionState {
        final String key;
        final Set<String> eventIds = new LinkedHashSet<>();
        String scopeType;
        String type;
        String alertLevel;
        Instant windowStart;
        Instant windowEnd;
        String description;
        List<Place> places = List.of();
        String source;
        Instant firstAlertAt;
        Instant lastAlertAt;

        DisruptionState(String key) {
            this.key = key;
        }
    }

    private static final class BookingState {
        final String bookingId;
        final Set<String> sagas = new LinkedHashSet<>();
        String customer;
        String language;
        String impactKey;
        String disruptionType;
        String severityBand;
        int severityScore;
        int affectedItems;
        Instant impactedAt;
        MessageView latestMessage;
        Instant updatedAt;

        BookingState(String bookingId) {
            this.bookingId = bookingId;
        }

        void touch(Instant at) {
            updatedAt = max(updatedAt, at);
        }
    }

    private static final class SagaState {
        final String sagaId;
        final String bookingId;
        final String impactId;
        final Deque<ProgressEntry> timeline = new ArrayDeque<>();
        String status;
        String step;
        String stepStatus;
        int attempt;
        String detail;
        long sequence;
        Instant startedAt;
        Instant updatedAt;
        String outcome;
        String failedStep;
        String failureReason;
        String messageId;

        SagaState(String sagaId, String bookingId, String impactId) {
            this.sagaId = sagaId;
            this.bookingId = bookingId;
            this.impactId = impactId;
        }
    }

    /** For tests: the keys of everything held, to check eviction. */
    Map<String, Integer> counts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("disruptions", disruptions.size());
        counts.put("bookings", bookings.size());
        counts.put("sagas", sagas.size());
        return counts;
    }
}
