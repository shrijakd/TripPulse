package com.trippulse.supplier.adapter.out.simulated;

import com.trippulse.supplier.application.port.in.ChaosSettings;
import com.trippulse.supplier.domain.SupplierType;
import com.trippulse.supplier.domain.SupplierUnavailableException;
import com.trippulse.supplier.domain.SupplierUnavailableException.Reason;

import java.time.Duration;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.DoubleSupplier;

/**
 * The faults currently injected into each simulated supplier. Read on every call, changed through
 * the chaos API.
 */
public final class ChaosControl {

    private final Map<SupplierType, AtomicReference<ChaosSettings>> settings = new EnumMap<>(SupplierType.class);
    private final DoubleSupplier random;

    /** Production: one generator per thread, so concurrent calls never share or contend on one. */
    public ChaosControl() {
        this(() -> ThreadLocalRandom.current().nextDouble());
    }

    /** Tests: a fixed sequence of draws in [0, 1). */
    public ChaosControl(DoubleSupplier random) {
        this.random = random;
        for (SupplierType type : SupplierType.values()) {
            settings.put(type, new AtomicReference<>(ChaosSettings.NONE));
        }
    }

    public ChaosSettings get(SupplierType type) {
        return settings.get(type).get();
    }

    public void set(SupplierType type, ChaosSettings value) {
        settings.get(type).set(value);
    }

    public Map<SupplierType, ChaosSettings> all() {
        Map<SupplierType, ChaosSettings> copy = new EnumMap<>(SupplierType.class);
        settings.forEach((type, ref) -> copy.put(type, ref.get()));
        return Collections.unmodifiableMap(copy);
    }

    public void reset() {
        settings.values().forEach(ref -> ref.set(ChaosSettings.NONE));
    }

    /** Applies the faults for one call: wait, then maybe fail. */
    void strike(SupplierType type, String operation) {
        ChaosSettings s = get(type);
        if (!s.appliesTo(operation)) {
            return;
        }
        if (!s.latency().isZero()) {
            try {
                Thread.sleep(s.latency());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SupplierUnavailableException(type, Reason.TRANSIENT, "interrupted", Duration.ofSeconds(1));
            }
        }
        if (s.outage()) {
            throw new SupplierUnavailableException(type, Reason.OUTAGE, type.key() + " supplier system is down", Duration.ofSeconds(10));
        }
        if (s.failureRate() > 0 && random.getAsDouble() < s.failureRate()) {
            throw new SupplierUnavailableException(type, Reason.TRANSIENT, type.key() + " supplier call failed", Duration.ofSeconds(1));
        }
    }
}
