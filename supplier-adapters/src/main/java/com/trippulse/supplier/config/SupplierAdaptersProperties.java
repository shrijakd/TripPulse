package com.trippulse.supplier.config;

import com.trippulse.supplier.domain.SupplierType;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Map;

/**
 * @param holdTtl              how long a hold reserves inventory before it expires
 * @param holdExpirySweep      how often expired holds are released
 * @param soldOutPercent       share of generated slots that are sold out (0-100)
 * @param slotStep             spacing of tour, guide and coach slots
 * @param maxSlotsPerSupplier  slots generated per supplier and search
 * @param capacity             holds one offer can take, per supplier type
 */
@ConfigurationProperties("trippulse.suppliers")
public record SupplierAdaptersProperties(
        @DefaultValue("15m") Duration holdTtl,
        @DefaultValue("30s") Duration holdExpirySweep,
        @DefaultValue("20") int soldOutPercent,
        @DefaultValue("1h") Duration slotStep,
        @DefaultValue("12") int maxSlotsPerSupplier,
        Map<SupplierType, Integer> capacity) {

    public SupplierAdaptersProperties {
        capacity = capacity == null || capacity.isEmpty()
                ? Map.of(SupplierType.HOTEL, 50, SupplierType.TOUR, 30, SupplierType.GUIDE, 8, SupplierType.COACH, 20)
                : Map.copyOf(capacity);
    }
}
