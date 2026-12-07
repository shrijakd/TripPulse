package com.trippulse.domain.impact;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.disruption.AlertLevel;
import com.trippulse.domain.disruption.Disruption;
import com.trippulse.domain.shared.Preconditions;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Deterministic, rule-based severity scoring (0-100).
 *
 * <p>Why rules and not a model: the score decides whether a saga starts and how urgently a human
 * looks at it. Operators need to know exactly why a booking scored 88, auditors need the same
 * input to always give the same output, and there is no labelled training data yet. Each rule
 * adds points and records a factor string:
 *
 * <pre>
 *   base     by disruption type (delays scale with minutes)      10..45
 *   alert    source alert level                                   0..15
 *   items    weighted by item type; knock-on items count half     0..30
 *   urgency  earliest affected item starts within 6h / 24h        0..15
 * </pre>
 *
 * The parts add up to at most 100, so no clamping hides information.
 */
public final class SeverityScorer {

    static final int MAX_ITEM_POINTS = 30;
    static final Duration IMMINENT = Duration.ofHours(6);
    static final Duration SOON = Duration.ofHours(24);

    public SeverityScore score(Disruption disruption, List<AffectedItem> affected, Instant now) {
        Preconditions.requireNonNull(disruption, "disruption");
        Preconditions.requireNonNull(affected, "affected");
        Preconditions.requireNonNull(now, "now");

        List<String> factors = new ArrayList<>();
        double total = 0;

        int base = basePoints(disruption);
        factors.add("base " + describe(disruption) + " +" + base);
        total += base;

        int alert = alertPoints(disruption.level());
        if (alert > 0) {
            factors.add("alert " + disruption.level() + " +" + alert);
            total += alert;
        }

        double items = Math.min(MAX_ITEM_POINTS, affected.stream().mapToDouble(SeverityScorer::itemPoints).sum());
        if (items > 0) {
            long direct = affected.stream().filter(a -> a.kind() == ImpactKind.DIRECT).count();
            factors.add("items %d direct/%d knock-on +%s".formatted(direct, affected.size() - direct, fmt(items)));
            total += items;
        }

        int urgency = urgencyPoints(affected, now);
        if (urgency > 0) {
            factors.add("urgency starts within " + (urgency == 15 ? "6h" : "24h") + " +" + urgency);
            total += urgency;
        }

        return SeverityScore.of((int) Math.min(100, Math.round(total)), factors);
    }

    static int basePoints(Disruption d) {
        return switch (d.type()) {
            case FLIGHT_DELAY -> 10 + (int) Math.min(30, d.delay().toMinutes() / 6);
            case FLIGHT_CANCELLATION -> 45;
            case AIRPORT_CLOSURE -> 40;
            case SUPPLIER_CLOSURE -> 35;
            case SEVERE_WEATHER -> 25;
        };
    }

    static int alertPoints(AlertLevel level) {
        return switch (level) {
            case LOW -> 0;
            case MODERATE -> 5;
            case HIGH -> 10;
            case CRITICAL -> 15;
        };
    }

    /** Tours are time-bound and often non-refundable; hotels can usually absorb a late arrival. */
    static int typeWeight(ItemType type) {
        return switch (type) {
            case TOUR -> 12;
            case FLIGHT -> 10;
            case COACH -> 8;
            case GUIDE -> 6;
            case HOTEL -> 5;
        };
    }

    private static double itemPoints(AffectedItem item) {
        double weight = typeWeight(item.itemType());
        return item.kind() == ImpactKind.DIRECT ? weight : weight / 2;
    }

    private static int urgencyPoints(List<AffectedItem> affected, Instant now) {
        return affected.stream()
                .map(a -> a.window().start())
                .min(Comparator.naturalOrder())
                .map(earliest -> {
                    Duration lead = Duration.between(now, earliest);
                    if (lead.compareTo(IMMINENT) <= 0) {
                        return 15;
                    }
                    return lead.compareTo(SOON) <= 0 ? 8 : 0;
                })
                .orElse(0);
    }

    private static String describe(Disruption d) {
        return switch (d.type()) {
            case FLIGHT_DELAY -> "FLIGHT_DELAY(" + d.delay().toMinutes() + "m)";
            default -> d.type().name();
        };
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
    }
}
