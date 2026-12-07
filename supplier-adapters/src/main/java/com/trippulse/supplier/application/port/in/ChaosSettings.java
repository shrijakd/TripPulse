package com.trippulse.supplier.application.port.in;

import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Fault injection for one simulated supplier type.
 *
 * @param outage      every call fails
 * @param failureRate share of calls that fail at random, 0.0 to 1.0
 * @param latency     added to every call (slow calls also trip the circuit breaker)
 * @param operations  which operations the faults apply to (search, hold, confirm, release, get,
 *                    cancel); empty means all. "Holds fail but searches work" is how an outage
 *                    mid-saga is staged, so compensation has something to release.
 */
public record ChaosSettings(boolean outage, double failureRate, Duration latency, Set<String> operations) {

    public static final Set<String> OPERATIONS = Set.of("search", "hold", "confirm", "release", "get", "cancel");
    public static final ChaosSettings NONE = new ChaosSettings(false, 0.0, Duration.ZERO, Set.of());

    public ChaosSettings {
        if (Double.isNaN(failureRate) || failureRate < 0.0 || failureRate > 1.0) {
            throw new IllegalArgumentException("failureRate must be between 0.0 and 1.0");
        }
        latency = latency == null ? Duration.ZERO : latency;
        if (latency.isNegative() || latency.compareTo(Duration.ofSeconds(30)) > 0) {
            throw new IllegalArgumentException("latency must be between 0 and 30s");
        }
        Set<String> ops = new TreeSet<>();
        if (operations != null) {
            for (String op : operations) {
                String o = op == null ? "" : op.trim().toLowerCase(Locale.ROOT);
                if (!OPERATIONS.contains(o)) {
                    throw new IllegalArgumentException("unknown operation '" + op + "', expected one of " + new TreeSet<>(OPERATIONS));
                }
                ops.add(o);
            }
        }
        operations = Set.copyOf(ops);
    }

    public ChaosSettings(boolean outage, double failureRate, Duration latency) {
        this(outage, failureRate, latency, Set.of());
    }

    public boolean appliesTo(String operation) {
        return operations.isEmpty() || operations.contains(operation);
    }
}
