package com.trippulse.supplier.adapter.out.resilience;

import com.trippulse.supplier.application.port.out.SupplierSystem;
import com.trippulse.supplier.domain.AlternativesQuery;
import com.trippulse.supplier.domain.Cancellation;
import com.trippulse.supplier.domain.Hold;
import com.trippulse.supplier.domain.HoldPlacement;
import com.trippulse.supplier.domain.Offer;
import com.trippulse.supplier.domain.SupplierType;
import com.trippulse.supplier.domain.SupplierUnavailableException;
import com.trippulse.supplier.domain.SupplierUnavailableException.Reason;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;

import java.time.Duration;
import java.util.List;
import java.util.function.Supplier;

/**
 * Wraps one supplier system in its own bulkhead, circuit breaker and retry, named after the type
 * ({@code hotel}, {@code tour} ...), so their settings come from {@code resilience4j.*.instances}.
 *
 * <p>Order, outermost first: <b>Retry -> CircuitBreaker -> Bulkhead -> call</b>. The same order
 * Resilience4j's annotations use.
 * <ul>
 *   <li>Every retry attempt is seen by the breaker, so a dead supplier opens it quickly.</li>
 *   <li>Only {@link SupplierUnavailableException} is retried and recorded as a failure. A business
 *       "no" (sold out, expired hold) passes straight through: it says nothing about health.</li>
 *   <li>An open breaker fails in microseconds without calling the supplier and is not retried
 *       here. The caller (the saga) retries later, with its own durable backoff.</li>
 * </ul>
 * Retrying writes is safe because every write is idempotent (holds carry an idempotency key).
 */
public final class ResilientSupplierSystem implements SupplierSystem {

    private final SupplierSystem delegate;
    private final CircuitBreaker breaker;
    private final Retry retry;
    private final Bulkhead bulkhead;

    public ResilientSupplierSystem(SupplierSystem delegate, CircuitBreakerRegistry breakers, RetryRegistry retries,
                                   BulkheadRegistry bulkheads) {
        this.delegate = delegate;
        String name = delegate.type().key();
        this.breaker = breakers.circuitBreaker(name);
        this.retry = retries.retry(name);
        this.bulkhead = bulkheads.bulkhead(name);
    }

    @Override
    public SupplierType type() {
        return delegate.type();
    }

    @Override
    public List<Offer> search(AlternativesQuery query) {
        return guarded(() -> delegate.search(query));
    }

    @Override
    public HoldPlacement placeHold(String offerId, String bookingId, String idempotencyKey) {
        return guarded(() -> delegate.placeHold(offerId, bookingId, idempotencyKey));
    }

    @Override
    public Hold confirm(String holdId) {
        return guarded(() -> delegate.confirm(holdId));
    }

    @Override
    public Hold release(String holdId) {
        return guarded(() -> delegate.release(holdId));
    }

    @Override
    public Hold hold(String holdId) {
        return guarded(() -> delegate.hold(holdId));
    }

    @Override
    public Cancellation cancelReservation(String reference) {
        return guarded(() -> delegate.cancelReservation(reference));
    }

    public CircuitBreaker.State breakerState() {
        return breaker.getState();
    }

    private <T> T guarded(Supplier<T> call) {
        Supplier<T> decorated = Bulkhead.decorateSupplier(bulkhead, call);
        decorated = CircuitBreaker.decorateSupplier(breaker, decorated);
        decorated = Retry.decorateSupplier(retry, decorated);
        try {
            return decorated.get();
        } catch (CallNotPermittedException e) {
            throw new SupplierUnavailableException(type(), Reason.CIRCUIT_OPEN,
                    "circuit breaker for " + type().key() + " suppliers is open", openWait());
        } catch (BulkheadFullException e) {
            throw new SupplierUnavailableException(type(), Reason.BULKHEAD_FULL,
                    "too many concurrent calls to " + type().key() + " suppliers", Duration.ofSeconds(1));
        }
    }

    private Duration openWait() {
        long millis = breaker.getCircuitBreakerConfig().getWaitIntervalFunctionInOpenState().apply(1);
        return Duration.ofMillis(Math.max(1000, millis));
    }
}
