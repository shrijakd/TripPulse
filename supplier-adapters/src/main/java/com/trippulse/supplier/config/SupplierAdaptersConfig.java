package com.trippulse.supplier.config;

import com.trippulse.supplier.adapter.out.metrics.MicrometerSupplierMetrics;
import com.trippulse.supplier.adapter.out.resilience.ResilientSupplierSystem;
import com.trippulse.supplier.adapter.out.simulated.ChaosControl;
import com.trippulse.supplier.adapter.out.simulated.SimulatedSupplierSystem;
import com.trippulse.supplier.application.SupplierService;
import com.trippulse.supplier.application.port.in.ChaosOperations;
import com.trippulse.supplier.application.port.in.SupplierOperations;
import com.trippulse.supplier.application.port.out.SupplierSystem;
import com.trippulse.supplier.domain.Inventory;
import com.trippulse.supplier.domain.SupplierCatalog;
import com.trippulse.supplier.domain.SupplierType;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Clock;
import java.util.Arrays;
import java.util.List;

/**
 * Composition root. The simulated systems are deliberately <b>not</b> beans of type
 * {@link SupplierSystem}: only their resilient wrappers are reachable, so nothing can call a
 * supplier without its breaker, retry and bulkhead.
 */
@Configuration(proxyBeanMethods = false)
class SupplierAdaptersConfig {

    private static final Logger log = LoggerFactory.getLogger(SupplierAdaptersConfig.class);

    /** Holder for the raw simulators, used only by the hold-expiry job. */
    record SimulatedSuppliers(List<SimulatedSupplierSystem> systems) {
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    ChaosControl chaosControl() {
        return new ChaosControl();
    }

    @Bean
    Inventory inventory(SupplierAdaptersProperties props) {
        return new Inventory(SupplierCatalog.demo(), props.soldOutPercent(), props.slotStep(),
                props.maxSlotsPerSupplier(), props.capacity());
    }

    @Bean
    SimulatedSuppliers simulatedSuppliers(Inventory inventory, ChaosControl chaos, Clock clock, SupplierAdaptersProperties props) {
        return new SimulatedSuppliers(Arrays.stream(SupplierType.values())
                .map(type -> new SimulatedSupplierSystem(type, inventory, chaos, clock, props.holdTtl()))
                .toList());
    }

    @Bean
    SupplierOperations supplierOperations(SimulatedSuppliers simulated, CircuitBreakerRegistry breakers,
                                          RetryRegistry retries, BulkheadRegistry bulkheads, MeterRegistry meters) {
        List<SupplierSystem> resilient = simulated.systems().stream()
                .<SupplierSystem>map(s -> new ResilientSupplierSystem(s, breakers, retries, bulkheads))
                .toList();
        return new SupplierService(resilient, new MicrometerSupplierMetrics(meters));
    }

    @Bean
    ChaosOperations chaosOperations(ChaosControl chaos, CircuitBreakerRegistry breakers) {
        return new ChaosAdministration(chaos, breakers);
    }

    @Bean
    HoldExpiryJob holdExpiryJob(SimulatedSuppliers simulated) {
        return new HoldExpiryJob(simulated);
    }

    static final class HoldExpiryJob {

        private final SimulatedSuppliers simulated;

        HoldExpiryJob(SimulatedSuppliers simulated) {
            this.simulated = simulated;
        }

        @Scheduled(fixedDelayString = "${trippulse.suppliers.hold-expiry-sweep:30s}")
        void expire() {
            int expired = simulated.systems().stream().mapToInt(SimulatedSupplierSystem::expireHolds).sum();
            if (expired > 0) {
                log.info("Expired {} unconfirmed holds", expired);
            }
        }
    }
}
