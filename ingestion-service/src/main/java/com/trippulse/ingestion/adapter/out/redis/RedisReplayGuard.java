package com.trippulse.ingestion.adapter.out.redis;

import com.trippulse.domain.shared.DisruptionId;
import com.trippulse.ingestion.application.port.out.ReplayGuard;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

/**
 * {@code SET tp:ingest:seen:<eventId> 1 NX EX <ttl>}: one atomic round trip claims an event.
 *
 * <p><b>Fails open.</b> If Redis is unreachable, the event is published anyway and a counter
 * records it. Losing a real disruption (fail closed) is worse than a duplicate, and duplicates are
 * harmless: eventIds are deterministic and every consumer de-duplicates on them.
 */
public class RedisReplayGuard implements ReplayGuard {

    private static final Logger log = LoggerFactory.getLogger(RedisReplayGuard.class);
    static final String PREFIX = "tp:ingest:seen:";

    private final StringRedisTemplate redis;
    private final Duration ttl;
    private final Counter failOpen;

    public RedisReplayGuard(StringRedisTemplate redis, Duration ttl, MeterRegistry meters) {
        this.redis = redis;
        this.ttl = ttl;
        this.failOpen = Counter.builder("trippulse.ingestion.replay_guard.fail_open")
                .description("Events published without a replay check because Redis was unavailable")
                .register(meters);
    }

    @Override
    public boolean claim(DisruptionId eventId) {
        try {
            Boolean claimed = redis.opsForValue().setIfAbsent(PREFIX + eventId.value(), "1", ttl);
            return !Boolean.FALSE.equals(claimed);
        } catch (DataAccessException e) {
            failOpen.increment();
            log.warn("Replay guard unavailable, publishing {} without a replay check: {} ({})", eventId, e.getMessage(),
                    NestedExceptionUtils.getMostSpecificCause(e).toString());
            return true;
        }
    }

    @Override
    public void release(DisruptionId eventId) {
        try {
            redis.delete(PREFIX + eventId.value());
        } catch (DataAccessException e) {
            log.warn("Could not release replay claim for {}; a retry within {} will be treated as a duplicate",
                    eventId, ttl, e);
        }
    }
}
