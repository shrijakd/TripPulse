# ADR 0011: Ops dashboard: an in-memory projection from Kafka, STOMP snapshot + deltas, overrides through the orchestrator

- Status: Accepted
- Date: 2026-12-08

## Context

Agents need one screen that shows, live: the active disruptions and where they are, the bookings
they hit, how each booking's rebooking saga is progressing, and buttons to approve, reject or
retry a saga. During a storm the pipeline produces thousands of events a minute across five
topics (`disruptions.raw`, `bookings.impacted`, `rebooking.saga.progress`, `rebooking.outcomes`,
`comms.generated`). The spec asks for a React + TypeScript UI over a STOMP WebSocket.

The data is owned elsewhere: the orchestrator owns saga state, the communication service owns
messages. The dashboard must not become a second place where that state is decided.

## Decisions

**1. A read model built from Kafka, held in memory, rebuilt on every start.** The dashboard
consumes the five topics into `OpsView`, a pure fold with bounded memory (disruptions dropped 6 h
after their window ends, at most 5 sagas per booking, at most 5,000 bookings, finished ones evicted
first). It stores nothing. Each instance uses its own consumer group (`ops-dashboard-<uuid>`),
never commits offsets, and on every partition assignment seeks back 24 hours. A restart, a new
instance or a rebalance rebuilds the same picture from the log, so there is no database to
migrate and no cache to go stale. A busy day's 24 hours replay in seconds.

The caps need one more piece of memory: the ids of sagas they dropped (a bounded set). Events
arrive in any order, so a late progress event for a saga the cap already dropped would otherwise
bring it back as a half-built `RUNNING` saga. The live demo showed 1,766 such ghosts before this
fix; after it, the view's saga states matched the orchestrator's database.

Why not query the services? The screen would need fan-out calls on every refresh, the services
would carry the dashboard's load, and "live" would mean polling. Why not a database? The log
already is the durable store; a second copy adds a write path and drift.

**2. The fold accepts events in any order.** The five topics are read concurrently, so a saga's
outcome can arrive before its impact. Every rule holds in any arrival order: entities are created
on first mention; saga progress applies only if its per-saga sequence is newer; once an outcome
is known the saga stays in its terminal status; alerts are counted by event id, so redelivery is
not double-counted. `OpsViewTest` covers each case.

**3. Snapshot + versioned deltas over STOMP.** Every change bumps a version. Every 250 ms a single
thread flushes the entities touched since the last flush, each once, in its current state (a
storm becomes a few batched frames per second, not thousands). Large batches are split at 200
entities per frame; every part carries the same `fromVersion`/`toVersion`. The browser:

1. connects and subscribes to `/topic/ops`, buffering what arrives;
2. fetches `GET /api/v1/ops/snapshot`, which states the version it reflects;
3. applies buffered and later deltas with `toVersion` above the snapshot's version.

Deltas carry full entity state, so applying a part twice is harmless. A delta whose `fromVersion`
is beyond the last version seen means one was missed; the client fetches a new snapshot over the
same socket. The rules are a pure reducer in `ui/src/store.ts`, unit-tested without a socket. The
broker preserves publish order per session, and a client that falls 4 MB behind is disconnected
rather than slowing everyone down; it reconnects and resyncs.

An in-memory simple broker is enough: there is one topic, and every instance builds its own view
from Kafka, so instances share nothing. A relay to RabbitMQ or ActiveMQ would only be needed for
user-specific queues across instances.

**4. Overrides go to the orchestrator with the caller's own token.** Approve, reject and retry
are `POST /api/v1/ops/sagas/{id}/{action}` on the dashboard, relayed to the orchestrator with the
same `Authorization` header. The orchestrator checks the token again, decides whether the action
is allowed in the saga's state, and records the person from the token's subject. Its answer
(200, 201, 403, 404, 409 with problem details) is passed back unchanged. The dashboard holds no
service account that could act for anyone, validates input before it reaches a URL (UUID,
action name, a note of at most 500 characters), and writes one audit line per override
(`trippulse.audit`: who, what, which saga, the answer).

The UI shows only the buttons that should work (approve and reject while `AWAITING_APPROVAL`;
retry by the policy below), but that is presentation: the orchestrator is the authority.

**5. Retry is a new saga, not a reset.** A saga that ended can be retried only as a new saga for the
same impact (round n+1, id derived from impact id and round, `(impact_id, round)` unique), so the
original's history stays intact, two clicks cannot start two retries, and the old saga links to the
new one (`supersededBy`). The orchestrator classifies each terminal state:

| Ended as | Retry policy | Who may retry |
|---|---|---|
| `COMPENSATED` (rolled back cleanly), `REJECTED` | `SAFE` | any agent |
| `FAILED` (compensation could not finish; manual review) | `NEEDS_REVIEW` | admins only, after checking the suppliers |
| anything else | `NOT_RETRYABLE` | no one |

Retries are counted separately and are excluded from the decision-latency SLO, which measures the
pipeline's first reaction to a disruption.

**6. The UI is built by Maven into the jar.** `frontend-maven-plugin` installs a pinned Node into
`target/`, runs `npm ci`, type-checks and runs Vitest in the test phase, and writes the Vite bundle
to `target/classes/static`. `./mvnw verify` and the Docker build need no local Node, and the UI is
served from the same origin as the API and the WebSocket, so there is no CORS to configure.

## Consequences

- Each dashboard instance holds its own copy of the last 24 hours in memory (tens of MB at the
  caps). More instances mean more consumers reading the same topics, which Kafka handles well.
- The view is eventually consistent: a quarter of a second of batching plus consumer lag. An
  override's effect appears when the orchestrator's events come back through Kafka, which is also
  the proof that it happened.
- Data older than the replay window is not on screen; the services' own APIs remain the history.
- The map is a schematic built from a table of the demo airports. A code outside the table is not
  drawn, but the disruption still appears in the list.
