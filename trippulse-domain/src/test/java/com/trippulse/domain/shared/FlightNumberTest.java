package com.trippulse.domain.shared;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class FlightNumberTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
            "BA117,   BA0117",
            "ba117,   BA0117",
            "BA 117,  BA0117",
            "BA0117,  BA0117",
            "U21234,  U21234",
            "LH7,     LH0007",
            "AZ204D,  AZ0204D",
    })
    void canonicalisesSoFeedAndBookingSystemJoin(String raw, String expected) {
        assertThat(FlightNumber.of(raw).value()).isEqualTo(expected);
    }

    @Test
    void equalAfterCanonicalisation() {
        assertThat(FlightNumber.of("ba 117")).isEqualTo(FlightNumber.of("BA0117"));
    }

    @Test
    void exposesCarrierCode() {
        assertThat(FlightNumber.of("U2123").carrierCode()).isEqualTo("U2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "B", "BA", "BA12345", "11123", "BAX12", "BA-117"})
    void rejectsInvalidDesignators(String raw) {
        assertThatIllegalArgumentException().isThrownBy(() -> FlightNumber.of(raw));
    }
}
