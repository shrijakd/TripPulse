package com.trippulse.orchestrator.adapter.out.redis;

import com.trippulse.orchestrator.application.port.out.BookingLocks;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Per-booking lock: {@code SET tp:orch:lock:<bookingId> <token> NX PX <ttl>}, released with a Lua
 * compare-and-delete so a worker whose lock already expired cannot delete the next holder's lock.
 *
 * <p>The TTL bounds how long a crashed worker blocks a booking. If a lock ever expires while its
 * holder is still working, the saga's optimistic version check stops the second writer.
 *
 * <p><b>Fails open</b> when Redis is down, for the same reason: correctness does not depend on it.
 */
public final class RedisBookingLocks implements BookingLocks {

    private static final Logger log = LoggerFactory.getLogger(RedisBookingLocks.class);
    static final String PREFIX = "tp:orch:lock:";

    private static final RedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            if redis.call('get', KEYS[1]) == ARGV[1] then
                return redis.call('del', KEYS[1])
            end
            return 0""", Long.class);

    private final StringRedisTemplate redis;
    private final Duration ttl;
    private final Counter failOpen;

    public RedisBookingLocks(StringRedisTemplate redis, Duration ttl, MeterRegistry meters) {
        this.redis = redis;
        this.ttl = ttl;
        this.failOpen = Counter.builder("trippulse.orchestrator.redis.fail_open")
                .tag("use", "lock")
                .description("Redis calls that failed and were bypassed")
                .register(meters);
    }

    @Override
    public Optional<Lock> tryLock(String bookingId) {
        String key = PREFIX + bookingId;
        String token = UUID.randomUUID().toString();
        try {
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, token, ttl))) {
                return Optional.empty();
            }
        } catch (DataAccessException e) {
            failOpen.increment();
            log.warn("Booking lock unavailable, continuing without it: {}", e.getMessage());
            return Optional.of(() -> {
            });
        }
        return Optional.of(() -> release(key, token));
    }

    private void release(String key, String token) {
        try {
            redis.execute(RELEASE, List.of(key), token);
        } catch (DataAccessException e) {
            log.warn("Could not release {}; it expires in at most {}", key, ttl);
        }
    }
}
