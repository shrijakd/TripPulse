package com.trippulse.supplier.adapter.out.resilience;

import com.trippulse.supplier.application.port.out.SupplierSystem;
import com.trippulse.supplier.domain.AlternativesQuery;
import com.trippulse.supplier.domain.Cancellation;
import com.trippulse.supplier.domain.Hold;
import com.trippulse.supplier.domain.HoldPlacement;
import com.trippulse.supplier.domain.Offer;
import com.trippulse.supplier.domain.SupplierRejectedException;
import com.trippulse.supplier.domain.SupplierType;
import com.trippulse.supplier.domain.SupplierUnavailableException;
import com.trippulse.supplier.domain.SupplierUnavailableException.Reason;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Uses real Resilience4j registries configured like application.yml, with short waits. */
class ResilientSupplierSystemTest {

    static final AlternativesQuery QUERY = new AlternativesQuery(SupplierType.TOUR, "FCO", "", Instant.parse("2026-12-07T14:00:00Z"),
            Instant.parse("2026-12-07T17:00:00Z"), null, null, 5);

    final CircuitBreakerRegistry breakers = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
            .slidingWindowSize(10).minimumNumberOfCalls(4).failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofSeconds(10))
            .recordExceptions(SupplierUnavailableException.class)
            .ignoreExceptions(SupplierRejectedException.class, BulkheadFullException.class)
            .build());
    final RetryRegistry retries = RetryRegistry.of(RetryConfig.custom()
            .maxAttempts(3).waitDuration(Duration.ofMillis(1))
            .retryExceptions(SupplierUnavailableException.class).build());
    final BulkheadRegistry bulkheads = BulkheadRegistry.of(BulkheadConfig.custom()
            .maxConcurrentCalls(1).maxWaitDuration(Duration.ZERO).build());

    /** Fails the first {@code failures} calls with a transient error, then succeeds. */
    static final class Flaky implements SupplierSystem {
        final AtomicInteger calls = new AtomicInteger();
        volatile int failures;
        volatile RuntimeException error;
        volatile CountDownLatch block;

        @Override
        public SupplierType type() {
            return SupplierType.TOUR;
        }

        @Override
        public List<Offer> search(AlternativesQuery query) {
            int n = calls.incrementAndGet();
            if (block != null) {
                try {
                    block.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (error != null) {
                throw error;
            }
            if (n <= failures) {
                throw new SupplierUnavailableException(SupplierType.TOUR, Reason.TRANSIENT, "blip", null);
            }
            return List.of();
        }

        @Override
        public HoldPlacement placeHold(String offerId, String bookingId, String idempotencyKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Hold confirm(String holdId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Hold release(String holdId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Hold hold(String holdId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Cancellation cancelReservation(String reference) {
            throw new UnsupportedOperationException();
        }
    }

    final Flaky flaky = new Flaky();
    final ResilientSupplierSystem resilient = new ResilientSupplierSystem(flaky, breakers, retries, bulkheads);

    @Test
    void transientFailuresAreRetried() {
        flaky.failures = 2;

        assertThat(resilient.search(QUERY)).isEmpty();
        assertThat(flaky.calls).hasValue(3);
    }

    @Test
    void businessRejectionsAreNeitherRetriedNorCountedAgainstTheBreaker() {
        flaky.error = new SupplierRejectedException(SupplierRejectedException.Kind.OFFER_UNAVAILABLE, "sold out");

        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> resilient.search(QUERY)).isInstanceOf(SupplierRejectedException.class);
        }
        assertThat(flaky.calls).hasValue(10);
        assertThat(resilient.breakerState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void aDeadSupplierOpensTheBreakerAndThenIsNotCalledAtAll() {
        flaky.error = new SupplierUnavailableException(SupplierType.TOUR, Reason.OUTAGE, "down", null);

        assertThatThrownBy(() -> resilient.search(QUERY)).isInstanceOfSatisfying(SupplierUnavailableException.class,
                e -> assertThat(e.reason()).isEqualTo(Reason.OUTAGE));
        assertThatThrownBy(() -> resilient.search(QUERY)).isInstanceOf(SupplierUnavailableException.class);
        assertThat(resilient.breakerState()).isEqualTo(CircuitBreaker.State.OPEN);
        int callsWhenOpened = flaky.calls.get();

        assertThatThrownBy(() -> resilient.search(QUERY)).isInstanceOfSatisfying(SupplierUnavailableException.class, e -> {
            assertThat(e.reason()).isEqualTo(Reason.CIRCUIT_OPEN);
            assertThat(e.retryAfter()).isEqualTo(Duration.ofSeconds(10));
        });
        assertThat(flaky.calls).hasValue(callsWhenOpened);
    }

    @Test
    void breakersAreIsolatedPerSupplierType() {
        flaky.error = new SupplierUnavailableException(SupplierType.TOUR, Reason.OUTAGE, "down", null);
        assertThatThrownBy(() -> resilient.search(QUERY)).isInstanceOf(SupplierUnavailableException.class);
        assertThatThrownBy(() -> resilient.search(QUERY)).isInstanceOf(SupplierUnavailableException.class);

        assertThat(breakers.circuitBreaker("tour").getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(breakers.circuitBreaker("hotel").getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void aFullBulkheadRejectsImmediately() throws Exception {
        flaky.block = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var inFlight = executor.submit(() -> resilient.search(QUERY));
            while (flaky.calls.get() == 0) {
                Thread.onSpinWait();
            }

            assertThatThrownBy(() -> resilient.search(QUERY)).isInstanceOfSatisfying(SupplierUnavailableException.class,
                    e -> assertThat(e.reason()).isEqualTo(Reason.BULKHEAD_FULL));

            flaky.block.countDown();
            assertThat(inFlight.get(5, TimeUnit.SECONDS)).isEmpty();
        }
        assertThat(resilient.breakerState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }
}
