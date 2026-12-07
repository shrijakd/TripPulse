package com.trippulse.supplier.application;

import com.trippulse.supplier.MutableClock;
import com.trippulse.supplier.adapter.out.simulated.ChaosControl;
import com.trippulse.supplier.adapter.out.simulated.SimulatedSupplierSystem;
import com.trippulse.supplier.application.port.in.ChaosSettings;
import com.trippulse.supplier.application.port.out.SupplierMetrics;
import com.trippulse.supplier.application.port.out.SupplierSystem;
import com.trippulse.supplier.domain.AlternativesQuery;
import com.trippulse.supplier.domain.Inventory;
import com.trippulse.supplier.domain.SupplierCatalog;
import com.trippulse.supplier.domain.SupplierRejectedException;
import com.trippulse.supplier.domain.SupplierType;
import com.trippulse.supplier.domain.SupplierUnavailableException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SupplierServiceTest {

    final List<String> recorded = new ArrayList<>();
    final SupplierMetrics metrics = (type, op, outcome, d) -> recorded.add(type.key() + ":" + op + ":" + outcome);
    final ChaosControl chaos = new ChaosControl();
    final Inventory inventory = new Inventory(SupplierCatalog.demo(), 0, Duration.ofHours(1), 4, Map.of());
    final MutableClock clock = new MutableClock(Instant.parse("2026-12-07T08:00:00Z"));
    final SupplierService service = new SupplierService(Arrays.stream(SupplierType.values())
            .<SupplierSystem>map(t -> new SimulatedSupplierSystem(t, inventory, chaos, clock, Duration.ofMinutes(15)))
            .toList(), metrics);

    final AlternativesQuery query = new AlternativesQuery(SupplierType.COACH, "FCO", "COACH-FCO",
            Instant.parse("2026-12-07T12:00:00Z"), Instant.parse("2026-12-07T13:00:00Z"), null, null, 3);

    @Test
    void recordsEveryCallWithItsOutcome() {
        var offer = service.alternatives(query).getFirst();
        var hold = service.placeHold(SupplierType.COACH, offer.offerId(), "BK-1", "k1").hold();
        service.confirm(SupplierType.COACH, hold.holdId());
        assertThatThrownBy(() -> service.release(SupplierType.COACH, "HLD-x")).isInstanceOf(SupplierRejectedException.class);
        chaos.set(SupplierType.COACH, new ChaosSettings(true, 0, Duration.ZERO));
        assertThatThrownBy(() -> service.alternatives(query)).isInstanceOf(SupplierUnavailableException.class);

        assertThat(recorded).containsExactly("coach:search:ok", "coach:hold:ok", "coach:confirm:ok",
                "coach:release:rejected", "coach:search:outage");
    }

    @Test
    void holdsNeedAnIdempotencyKey() {
        assertThatThrownBy(() -> service.placeHold(SupplierType.COACH, "OFR_x", "BK-1", " "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(recorded).isEmpty();
    }

    @Test
    void everySupplierTypeNeedsASystem() {
        assertThatThrownBy(() -> new SupplierService(List.of(), metrics)).isInstanceOf(IllegalArgumentException.class);
    }
}
