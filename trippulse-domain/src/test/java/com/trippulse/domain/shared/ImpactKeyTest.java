package com.trippulse.domain.shared;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ImpactKeyTest {

    @Test
    void flightKeyStringForm() {
        ImpactKey key = ImpactKey.flight(FlightNumber.of("ba117"), LocalDate.of(2026, 12, 7));
        assertThat(key.value()).isEqualTo("FLT:BA0117:2026-12-07");
        assertThat(key.scopeType()).isEqualTo(ScopeType.FLIGHT);
    }

    @Test
    void locationAndSupplierKeyStringForms() {
        assertThat(ImpactKey.location(LocationCode.of("fco")).value()).isEqualTo("LOC:FCO");
        assertThat(ImpactKey.supplier(SupplierId.of("HTL-ROMA-01")).value()).isEqualTo("SUP:HTL-ROMA-01");
    }

    @ParameterizedTest
    @ValueSource(strings = {"FLT:BA0117:2026-12-07", "LOC:FCO", "SUP:HTL-ROMA-01"})
    void parseIsTheInverseOfValue(String raw) {
        assertThat(ImpactKey.parse(raw).value()).isEqualTo(raw);
    }

    @Test
    void parseCanonicalisesFlightNumbers() {
        assertThat(ImpactKey.parse("FLT:BA117:2026-12-07"))
                .isEqualTo(ImpactKey.parse("FLT:BA0117:2026-12-07"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "XYZ:1", "FLT:BA0117", "FLT:BA0117:07-12-2026", "LOC:FC", "LOC:FCO:x", "SUP:"})
    void parseRejectsMalformedKeys(String raw) {
        assertThatIllegalArgumentException().isThrownBy(() -> ImpactKey.parse(raw));
    }

    @Test
    void supplierIdsCannotContainTheKeySeparator() {
        assertThatIllegalArgumentException().isThrownBy(() -> SupplierId.of("HTL:1"));
    }
}
