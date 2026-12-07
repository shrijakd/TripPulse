package com.trippulse.supplier.application.port.in;

import com.trippulse.supplier.domain.SupplierType;

import java.util.Map;

/** Break the simulated suppliers on purpose, to watch the saga compensate. */
public interface ChaosOperations {

    Map<SupplierType, ChaosSettings> current();

    ChaosSettings set(SupplierType type, ChaosSettings settings);

    /** Clears all faults and closes every circuit breaker, ready for the next demo run. */
    void reset();
}
