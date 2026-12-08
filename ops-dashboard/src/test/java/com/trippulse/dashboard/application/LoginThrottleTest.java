package com.trippulse.dashboard.application;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class LoginThrottleTest {

    final Instant t0 = Instant.parse("2026-12-07T10:00:00Z");
    final LoginThrottle throttle = new LoginThrottle(3, Duration.ofMinutes(5), 100);

    @Test
    void blocksAfterTooManyFailuresUntilTheWindowEnds() {
        String key = LoginThrottle.key("agent", "10.0.0.1");
        for (int i = 0; i < 3; i++) {
            assertThat(throttle.blockedUntil(key, t0)).isEmpty();
            throttle.failed(key, t0.plusSeconds(i));
        }
        assertThat(throttle.blockedUntil(key, t0.plusSeconds(10))).contains(t0.plus(Duration.ofMinutes(5)));
        assertThat(throttle.blockedUntil(key, t0.plus(Duration.ofMinutes(5)))).isEmpty();
    }

    @Test
    void anotherAddressIsNotAffected() {
        String attacker = LoginThrottle.key("agent", "203.0.113.9");
        for (int i = 0; i < 5; i++) {
            throttle.failed(attacker, t0);
        }
        assertThat(throttle.blockedUntil(LoginThrottle.key("agent", "10.0.0.1"), t0)).isEmpty();
    }

    @Test
    void successClearsTheCount() {
        String key = LoginThrottle.key("Agent ", "10.0.0.1");
        throttle.failed(key, t0);
        throttle.failed(key, t0);
        throttle.succeeded(key);
        throttle.failed(key, t0);
        assertThat(throttle.blockedUntil(key, t0)).isEmpty();
        assertThat(key).isEqualTo(LoginThrottle.key("agent", "10.0.0.1"));
    }
}
