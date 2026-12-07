package com.trippulse.orchestrator.adapter.out.redis;

import com.trippulse.orchestrator.application.port.out.ImpactDeduplicator;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

/**
 * {@code SET tp:orch:impact:<impactId> 1 NX EX <ttl>} after the saga commits; {@code EXISTS} before.
 *
 * <p><b>Fails open.</b> If Redis is down the database's unique constraint still guarantees one saga
 * per impact; we only lose the shortcut.
 */
public final class RedisImpactDeduplicator implements ImpactDeduplicator {

    private static final Logger log = LoggerFactory.getLogger(RedisImpactDeduplicator.class);
    static final String PREFIX = "tp:orch:impact:";

    private final StringRedisTemplate redis;
    private final Duration ttl;
    private final Counter failOpen;

    public RedisImpactDeduplicator(StringRedisTemplate redis, Duration ttl, MeterRegistry meters) {
        this.redis = redis;
        this.ttl = ttl;
        this.failOpen = Counter.builder("trippulse.orchestrator.redis.fail_open")
                .tag("use", "idempotency")
                .description("Redis calls that failed and were bypassed")
                .register(meters);
    }

    @Override
    public boolean alreadySeen(String impactId) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(PREFIX + impactId));
        } catch (DataAccessException e) {
            failOpen.increment();
            log.debug("Idempotency check skipped, Redis unavailable: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public void remember(String impactId) {
        try {
            redis.opsForValue().setIfAbsent(PREFIX + impactId, "1", ttl);
        } catch (DataAccessException e) {
            failOpen.increment();
            log.debug("Could not remember impact {}: {}", impactId, e.getMessage());
        }
    }
}
