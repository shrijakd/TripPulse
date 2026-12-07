package com.trippulse.supplier.domain;

import java.time.Instant;

/** An original reservation cancelled because the saga replaced or dropped it. */
public record Cancellation(SupplierType type, String reference, Instant cancelledAt) {
}
