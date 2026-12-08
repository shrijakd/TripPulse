package com.trippulse.dashboard.application;

import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Slows down password guessing: after {@code maxFailures} failed sign-ins for one username from one
 * client address within {@code window}, further attempts are refused until the window has passed.
 *
 * <p>Keyed by username <em>and</em> address, so an attacker cannot lock a real agent out from
 * elsewhere. In memory, per instance: enough for a demo and a single dashboard; several instances
 * behind a load balancer would share it in Redis.
 */
public final class LoginThrottle {

    private record Window(Instant start, int failures) {
    }

    private final int maxFailures;
    private final Duration window;
    private final int maxTracked;
    private final Map<String, Window> failures = new ConcurrentHashMap<>();

    public LoginThrottle(int maxFailures, Duration window, int maxTracked) {
        if (maxFailures < 1 || window.isNegative() || window.isZero() || maxTracked < 1) {
            throw new IllegalArgumentException("invalid throttle settings");
        }
        this.maxFailures = maxFailures;
        this.window = window;
        this.maxTracked = maxTracked;
    }

    /** Empty if an attempt may go ahead; otherwise when the next one may. */
    public Optional<Instant> blockedUntil(String key, Instant now) {
        Window w = failures.get(key);
        if (w == null || !now.isBefore(w.start().plus(window))) {
            return Optional.empty();
        }
        return w.failures() >= maxFailures ? Optional.of(w.start().plus(window)) : Optional.empty();
    }

    public void failed(String key, Instant now) {
        if (failures.size() >= maxTracked) {
            prune(now);
        }
        failures.compute(key, (k, w) -> w == null || !now.isBefore(w.start().plus(window))
                ? new Window(now, 1) : new Window(w.start(), w.failures() + 1));
    }

    public void succeeded(String key) {
        failures.remove(key);
    }

    private void prune(Instant now) {
        for (Iterator<Map.Entry<String, Window>> it = failures.entrySet().iterator(); it.hasNext(); ) {
            if (!now.isBefore(it.next().getValue().start().plus(window))) {
                it.remove();
            }
        }
    }

    public static String key(String username, String clientAddress) {
        return (username == null ? "" : username.trim().toLowerCase(java.util.Locale.ROOT)) + "|" + clientAddress;
    }
}
