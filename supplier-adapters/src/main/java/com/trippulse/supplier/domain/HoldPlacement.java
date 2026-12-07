package com.trippulse.supplier.domain;

/**
 * The result of placing a hold.
 *
 * @param replayed true when the idempotency key had been seen before and the existing hold is
 *                 returned instead of a new one (HTTP 200 instead of 201)
 */
public record HoldPlacement(Hold hold, boolean replayed) {
}
