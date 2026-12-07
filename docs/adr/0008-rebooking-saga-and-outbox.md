# ADR 0008: Rebooking: an orchestrated saga, a transactional outbox, and per-booking ordering

- Status: Accepted
- Date: 2026-12-07

## Context

For every `bookings.impacted` record, the rebooking orchestrator must find replacements for the
items the traveller can no longer use, hold them, confirm them, and cancel the originals. All of
this happens across suppliers that have no shared transaction and that fail in every way a remote
system can. The requirements:

- **Exactly-once effect.** Kafka delivers at least once, and the impact engine can re-assess the
  same facts. A booking must never be rebooked twice for the same impact.
- **All or nothing per booking.** If the tour cannot be held, the hotel hold placed a second earlier
  must be released.
- **Crash safety.** A restart between "hold placed" and "hold recorded" must not lose or duplicate
  anything.
- **p95 under 2 s** from disruption ingestion to decision, under 5k events/min.
- **A person stays in control** of changes that matter (cancelling an item, or rewriting most of a
  trip).

## Decisions

**1. Orchestration, not choreography.** One service owns the plan and drives the suppliers over
HTTP. The saga is a plain-Java state machine (`Saga`) with no I/O. It only accepts legal
transitions and records the events it wants published. `SagaExecutor` does the I/O and persists
after every step, so the stored saga always shows exactly what has been done at the suppliers.
With choreography, every supplier adapter would need to understand compensation, and the
undo logic would be spread across four services.

```
RECEIVED → FIND_ALTERNATIVES → (AWAITING_APPROVAL) → HOLD_ALL → CONFIRM_ALL → COMPLETED
                │ no option                │ reject              │ failure
                ▼                          ▼                     ▼
          FAILED (manual)              REJECTED           COMPENSATING → ROLLED_BACK
                                                                       → FAILED (manual review)
```

**2. Deterministic ids make every step idempotent.**
- The saga id is `UUIDv3("saga:" + impactId)`. A duplicate impact maps to the same saga, and the
  database rejects it through the unique `impact_id` column.
- The hold idempotency key is `sagaId:itemId:offerId`. A retried hold, even one retried after a
  crash, returns the original hold instead of placing a second one.
- Event ids are derived from saga id + sequence, so a re-published outbox row is de-duplicated
  downstream.

Redis (`tp:orch:impact:<id>`) is only the fast path for duplicates: a check before the database
work, and a write after the commit. If Redis is down the check fails open, and the unique
constraint still holds.

**3. Transactional outbox.** The saga row and the events it emitted (`SagaProgressEvent`,
`RebookingOutcome`) are written in one Postgres transaction. `OutboxRelay` polls every 100 ms with
`FOR UPDATE SKIP LOCKED` (so several instances can share the work), publishes the Avro
single-object encoding with the standard headers, and marks the rows published. This gives
at-least-once delivery that never loses events and never publishes an event for state that was
rolled back. Kafka transactions cannot do this, because they cannot cover the Postgres write.
The outbox lag is a health indicator and a metric.

**4. Optimistic locking plus a per-booking lease.** Each saga row has a `version`, so a stale
writer gets `ConcurrentSagaUpdateException` and backs off. The Redis lease
(`tp:orch:lock:<bookingId>`, released with a compare-and-delete Lua script) stops two instances
from driving sagas for the same booking at the same time. It fails open, because the version check
is the real guard.

**5. Per-booking FIFO.** Several impacts can hit one booking: the flight delay, then the airport
closure. Only the oldest unfinished saga for a booking may run. A saga that is waiting for
approval blocks later ones, because their plans were made against the same items. The
`booking_item` table records each item's current supplier, reservation and times. Later sagas
plan against what the booking looks like *now*, not against the snapshot in the impact event.

**6. Retries are data, not sleeps.** A failed step stores `nextAttemptAt` (exponential backoff
250 ms → 5 s, 3 attempts). A virtual-thread dispatcher, limited by a semaphore, runs sagas as
they become due. A recovery scan every 500 ms picks up anything due or orphaned by a crash. No
thread ever sleeps waiting for a supplier.

**7. Compensation is careful about what it cannot undo.** Holds are released in reverse order,
and each release is idempotent and retried up to 5 times. Once an original reservation has been
cancelled, a failure cannot be undone automatically: the traveller would have neither the old
booking nor the new one. Confirmation therefore confirms every new hold *before* cancelling any
original. If something still fails after an original is gone, the saga goes to
`FAILED` / manual review instead of pretending to roll back.

**8. Approval gate.** A plan that cancels an item (no alternative found) or changes more than
`max-auto-changes` (3) items stops at `AWAITING_APPROVAL` after planning and before any hold.
Holding first would look safer, but supplier holds expire after 15 minutes and an agent may take
hours, so holds would lapse anyway while blocking inventory other travellers could use. On
approval, the saga holds and confirms. If an offer has gone in the meantime, the next candidate is
tried, as usual. On rejection nothing has changed at any supplier. `POST /api/v1/sagas/{id}/approve
| reject` continues or ends the saga. In phase 6 the agent comes from the JWT instead of the
request body.

**9. Kafka consumer failures go to a DLT.** `ErrorHandlingDeserializer` + `DefaultErrorHandler`:
3 exponential retries for transient errors, then `bookings.impacted.DLT` with a `tp-dlt-reason`
header. Records that can never succeed (`IllegalArgumentException`, `NullPointerException`, bad
bytes) skip the retries. The consumer reads with `read_committed`, so it only sees impacts that
the impact engine's exactly-once transactions committed.

## Consequences

- Outcomes are published at least once, and consumers must de-duplicate on the event id. The
  contracts already carry it as a header.
- Saga state is queryable (`GET /api/v1/sagas`), which the ops dashboard in phase 6 builds on.
- `trippulse.rebooking.decision.latency` runs from the moment the *triggering* event entered
  TripPulse to the saga's decision, so the 2 s SLO is measured end to end, not per hop. For an
  alert that is the alert's ingestion time. For a trip booked or changed while a closure is in
  effect, it is the booking change. Without that distinction, such an impact would count the hours
  since the closure was announced. The impact engine stamps each `bookings.impacted` record with
  its trigger's timestamp, and the orchestrator uses the later of that and `disruptionIngestedAt`.
  Sagas that waited for an agent include the agent's time, so dashboards filter on the `outcome`
  tag.
- The orchestrator is a single point of decision. It scales horizontally: more consumer
  partitions, `SKIP LOCKED` relay, Redis leases. Its correctness never depends on running only
  one instance.
