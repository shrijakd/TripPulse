package com.trippulse.supplier.config;

import com.trippulse.supplier.adapter.out.simulated.ChaosControl;
import com.trippulse.supplier.application.port.in.ChaosOperations;
import com.trippulse.supplier.application.port.in.ChaosSettings;
import com.trippulse.supplier.domain.SupplierType;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/** Chaos switches plus a breaker reset, so a demo can start from a clean slate. */
final class ChaosAdministration implements ChaosOperations {

    private static final Logger log = LoggerFactory.getLogger(ChaosAdministration.class);

    private final ChaosControl chaos;
    private final CircuitBreakerRegistry breakers;

    ChaosAdministration(ChaosControl chaos, CircuitBreakerRegistry breakers) {
        this.chaos = chaos;
        this.breakers = breakers;
    }

    @Override
    public Map<SupplierType, ChaosSettings> current() {
        return chaos.all();
    }

    @Override
    public ChaosSettings set(SupplierType type, ChaosSettings settings) {
        chaos.set(type, settings);
        log.warn("Chaos for {} suppliers set to {}", type.key(), settings);
        return settings;
    }

    @Override
    public void reset() {
        chaos.reset();
        for (SupplierType type : SupplierType.values()) {
            breakers.circuitBreaker(type.key()).reset();
        }
        log.info("Chaos cleared and circuit breakers reset");
    }
}
