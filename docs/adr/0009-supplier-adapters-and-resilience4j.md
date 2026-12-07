# ADR 0009: Supplier adapters: one API, per-type Resilience4j, and built-in chaos

- Status: Accepted
- Date: 2026-12-07

## Context

Hotels, tour operators, guides and coach companies each have their own API, latency and failure
habits. The orchestrator should not know any of that: it needs search, hold, confirm, release and
cancel, with clear answers about which failures are worth retrying. A demo also needs supplier
failures on demand, and they must be repeatable.

## Decisions

**1. One uniform API per supplier type.** `/api/v1/suppliers/{hotel|tour|guide|coach}/…` with
`alternatives`, `holds` (with an `Idempotency-Key` header), `confirm`, `DELETE` (release or cancel),
and `reservations/{ref}/cancellation`. Each real supplier would be one more `SupplierSystem`
adapter behind the same port. The simulated one stands in for all of them.

**2. Status codes carry the retry decision.**

| Situation | Status | Orchestrator does |
|---|---|---|
| Offer sold out, hold expired / not active | 409 | tries the next candidate, or compensates; no retry |
| Unknown hold | 404 | treats a release as already done |
| Same idempotency key, different request | 422 | a bug: fails the step without retrying, then compensates |
| Outage, open circuit, bulkhead full | 503 + `Retry-After` | schedules a retry |

**3. Resilience4j per supplier type, in the order Retry → CircuitBreaker → Bulkhead → call.**
- A failing tour operator opens only the `tour` breaker. Hotels keep working.
- Retry is outermost, so each attempt is counted by the breaker, and once the breaker opens the
  retries stop quickly.
- Only `SupplierUnavailableException` is retried or recorded as a failure. A sold-out offer is a
  correct answer, not a sick supplier. `BulkheadFullException` means we are busy, not that the
  supplier is.
- Slow calls (over 1.5 s) count too, so a supplier that hangs opens the breaker before it uses
  up our threads.
- An open breaker reports `CIRCUIT_OPEN` with a `Retry-After`, and the health endpoint shows
  the state without marking the service DOWN.

The adapters retry briefly (3 tries, 100 ms → 200 ms) to cover blips. The orchestrator retries
slowly (seconds) to cover outages. The two layers have different jobs, so they do not multiply
into a retry storm.

**4. The simulated inventory is deterministic.**
- Offers are computed, not stored. The same query always returns the same slots.
- About 20% of slots are sold out, chosen by an FNV-1a hash.
- An offer id is self-describing (`OFR_` + base64url of type, supplier, location, start, end).
  Any instance can resolve it without shared state.
- Capacity, holds, confirmations and the hold expiry (15 min) live in an in-memory `HoldBook`.
  This keeps demos and tests repeatable without a database.

**5. Chaos is part of the API.** `PUT /api/v1/chaos/{type}` sets `outage`, `failureRate`,
`latencyMs` and an optional `operations` filter. `DELETE /api/v1/chaos` clears all of it and
closes the breakers. The operation filter matters for a real demo. With a full tour outage the
saga fails at search and holds nothing, so there is nothing to compensate. With
`{"outage": true, "operations": ["hold"]}`, searches work, the hotel is held, the tour hold
fails, and you can watch the hotel hold being released.

## Consequences

- Breaker state, call latency and outcomes per type and operation are in `/actuator/prometheus`
  (`trippulse.supplier.calls`, `resilience4j_*`) for the phase 7 dashboards.
- Holds are lost when the simulator restarts. That is acceptable for a simulator. A real adapter
  would get durability from the supplier itself.
- Adding a supplier type means adding a value to `SupplierType` and four Resilience4j instance
  lines. No orchestrator code changes.
