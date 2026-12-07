package com.trippulse.domain.shared;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

class LocationCodeTest {

    @Test
    void normalisesCaseAndWhitespace() {
        assertThat(LocationCode.of(" fco ").value()).isEqualTo("FCO");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "FC", "FCOO", "F1O", "F-O"})
    void rejectsNonIataCodes(String raw) {
        assertThatIllegalArgumentException().isThrownBy(() -> LocationCode.of(raw));
    }

    @Test
    void rejectsNull() {
        assertThatNullPointerException().isThrownBy(() -> LocationCode.of(null));
    }
}
