package com.trippulse.ingestion.adapter.out.redis;

import com.trippulse.domain.shared.DisruptionId;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisReplayGuardTest {

    private static final DisruptionId ID = DisruptionId.of("e-1");
    private static final Duration TTL = Duration.ofHours(24);

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final RedisReplayGuard guard = new RedisReplayGuard(redis, TTL, meters);

    {
        when(redis.opsForValue()).thenReturn(values);
    }

    @Test
    void claimsWithSetNxAndTtl() {
        when(values.setIfAbsent("tp:ingest:seen:e-1", "1", TTL)).thenReturn(true);

        assertThat(guard.claim(ID)).isTrue();
    }

    @Test
    void existingKeyMeansDuplicate() {
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);

        assertThat(guard.claim(ID)).isFalse();
    }

    @Test
    void failsOpenAndCountsWhenRedisIsDown() {
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("connection refused"));

        assertThat(guard.claim(ID)).isTrue();
        assertThat(meters.counter("trippulse.ingestion.replay_guard.fail_open").count()).isEqualTo(1);
    }

    @Test
    void releaseDeletesTheKeyAndSwallowsRedisErrors() {
        guard.release(ID);
        verify(redis).delete(eq("tp:ingest:seen:e-1"));

        when(redis.delete(anyString())).thenThrow(new RedisConnectionFailureException("down"));
        guard.release(ID);
    }
}
