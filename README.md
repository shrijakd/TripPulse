# TripPulse

An event-driven engine for travel disruptions. It takes in flight delays, severe weather and
supplier closures in real time, works out which bookings each one affects, rebooks them with a
saga (with a full undo if any supplier step fails), and writes AI-generated messages to customers
and agents.

> **Status: complete (all 7 phases).** Domain model, Avro contracts, local infrastructure, the
> ingestion service with its scenario simulator, the Kafka Streams impact engine, the rebooking
> saga with its supplier adapters, the AI communication service, the live ops dashboard with JWT
> security across every API, end-to-end tracing with metrics, SLO alerts and Grafana dashboards,
> a k6 load test, and a Helm chart for Kubernetes. Open item: under the load test's storms the
> 2-second decision target is not met yet (see [Load test](#load-test-a-storm-against-the-2-second-target)).

## Architecture

```mermaid
flowchart LR
    feeds[Flight / weather / supplier feeds<br/>+ scenario simulator] --> ing[ingestion-service]
    ing -- disruptions.raw --> ie[impact-engine<br/>Kafka Streams]
    bk[(bookings.itinerary<br/>compacted)] --> ie
    ie -- bookings.impacted --> orch[rebooking-orchestrator<br/>saga + outbox]
    orch <-->|HTTP + Resilience4j| sup[supplier-adapters<br/>hotel / tour / guide / coach]
    orch -- rebooking.saga.progress --> dash[ops-dashboard<br/>React + STOMP]
    orch -- rebooking.outcomes --> ai[ai-communication-service<br/>Spring AI]
    orch -- rebooking.outcomes --> dash
    ing -- disruptions.raw --> dash
    ie -- bookings.impacted --> dash
    ai -- comms.generated --> dash
    dash -. "approve / reject / retry<br/>(caller's JWT)" .-> orch
    orch --- pg[(PostgreSQL)]
    orch --- redis[(Redis)]
```

## Repository layout

| Path | What |
|---|---|
| `trippulse-domain/` | Shared kernel. Value objects and pure business rules (`ImpactAnalyzer`, `SeverityScorer`). Plain Java 21, no framework. |
| `trippulse-contracts/` | Avro schemas and generated classes, topic and header names. Every service depends on this. |
| `ingestion-service/` | Feed webhooks and poller, normalisation, Redis replay guard, scenario simulator, demo booking seeder. |
| `impact-engine/` | Kafka Streams: booking index by impact key, alert de-duplication into episodes, two-way disruption/booking matching, exactly-once `bookings.impacted`. |
| `rebooking-orchestrator/` | Saga per impact: find alternatives, approval gate, hold, confirm, cancel originals, compensation. Postgres saga store + transactional outbox, Redis idempotency and booking locks, DLT. |
| `supplier-adapters/` | One API for hotel, tour, guide and coach suppliers (simulated, deterministic), each behind its own Resilience4j retry, circuit breaker and bulkhead. Chaos switches for demos. |
| `trippulse-security/` | Shared Spring Security setup: stateless JWT resource server, role mapping (admin implies agent), RS256-only validation. Its test-jar mints tokens for every service's tests. |
| `trippulse-observability/` | Shared tracing and metrics setup: OpenTelemetry export, Kafka observation, latency histograms, trace-context helpers for the hops the frameworks miss. Its test-jar gives tests an in-memory tracer. |
| `ai-communication-service/` | A customer message and an agent summary per saga outcome. Spring AI (Anthropic, OpenAI or Ollama, or none), prompt templates, structured output, deterministic guardrails, a multilingual fallback template, a Postgres message log. |
| `ops-dashboard/` | The live operations view and the token issuer. Projects five topics into memory, pushes batched deltas over STOMP, relays approve / reject / retry to the orchestrator with the caller's token. React + TypeScript UI in `ops-dashboard/ui`, built into the jar by Maven. |
| `Dockerfile` | One multi-stage build for every service (`--build-arg MODULE=...`). |
| `http/` | Ready-to-run sample requests (VS Code REST Client / IntelliJ HTTP Client). |
| `infra/` | Topic definitions, Postgres init scripts; `infra/observability/`: Prometheus config, recording and alert rules with their tests, Tempo config, Grafana provisioning and the dashboard generator. |
| `load-test/` | The k6 storm test: partner feed traffic plus waves of real disruptions, checked against the 2-second decision SLO. |
| `deploy/helm/trippulse/` | Helm chart for the six services, with unit tests and production-like example values. |
| `docs/adr/` | Architecture decision records: the *why* behind each choice. |
| `docker-compose.yml` | The whole local stack. |

## Quick start

Prerequisites: JDK 21 and Docker. Maven is not needed because the wrapper downloads it.

```bash
# build and run all tests
./mvnw verify            # Windows: mvnw.cmd verify

# start the infrastructure
docker compose up -d
docker compose ps        # wait until everything shows "healthy"; kafka-init exits 0
```

| Service | URL / port on your machine |
|---|---|
| Kafka (from host) | `localhost:19092` |
| Schema Registry | http://localhost:18081 |
| Kafka UI (optional: `docker compose --profile tools up -d kafka-ui`) | http://localhost:18080 |
| **Grafana** | **http://localhost:13000** (dashboards open without sign-in; admin `admin` / `admin-demo-pass`) |
| Prometheus | http://localhost:19090 (targets, rules, alerts) |
| Tempo | http://localhost:13200 (query traces through Grafana's Explore) |
| PostgreSQL | `localhost:15432`, admin `trippulse_admin` / `trippulse_admin` |
| Redis | `localhost:16379` |
| ingestion-service | http://localhost:18101 (`/actuator/health`, `/actuator/prometheus`) |
| impact-engine | http://localhost:18102 (`/api/v1/impact/episodes`, `/actuator/health`) |
| rebooking-orchestrator | http://localhost:18103 (`/api/v1/sagas`, `/actuator/health`) |
| supplier-adapters | http://localhost:18104 (`/api/v1/chaos`, `/actuator/circuitbreakers`) |
| ai-communication-service | http://localhost:18105 (`/api/v1/communications`, `/api/v1/communications/llm`) |
| **ops-dashboard** | **http://localhost:18106** (the UI; sign in as `agent` / `agent-demo-pass` or `admin` / `admin-demo-pass`) |

Host ports are offset from the defaults so TripPulse can run next to other local projects.
Copy `.env.example` to `.env` to change them. Stop with `docker compose down`; add `-v` to also
delete the data volumes.

Every container has a memory limit and each JVM sizes its heap from it. Idle, the 13 containers
use about 2.4 GB together (measured on Docker Desktop with 3.5 GB), so the stack fits a laptop.
The integration tests start their own Kafka, Schema Registry, Postgres and Redis containers: with
both running, give Docker at least 6 GB of memory, or run `docker compose stop` before
`./mvnw verify`. With less memory, the tests fail at random as containers lose their connections.

## Sign in: every API needs a token

Since phase 6 every service checks a JWT. The ops dashboard issues them; the demo accounts'
passwords come from `.env` (defaults `agent-demo-pass` and `admin-demo-pass`). The commands below
use an admin token, which may do everything (an agent may read, approve, reject and retry, but not
seed data, play scenarios or switch chaos on):

```bash
TOKEN=$(curl -s -X POST localhost:18106/api/v1/auth/login -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin-demo-pass"}' | sed -E 's/.*"accessToken":"([^"]+)".*/\1/')
AUTH="Authorization: Bearer $TOKEN"
```

Tokens last 60 minutes. Without one the APIs answer 401; with the wrong role, 403. Health and
Prometheus endpoints, feed webhooks and the supplier API stay open. See
[ADR 0012](docs/adr/0012-jwt-security-and-roles.md).

## Try it: ingest disruptions

```bash
# 1. Seed 300 demo trips (London/Paris/Frankfurt/Madrid to Rome, Barcelona, Athens)
curl -H "$AUTH" -X POST "localhost:18101/api/v1/simulator/bookings?count=300&seed=42"

# 2. Play the storm. Speed 60 = a 6-hour storm's alerts arrive in about a minute.
curl -H "$AUTH" -X POST "localhost:18101/api/v1/simulator/scenarios/storm-closes-airport/runs?speed=60"

# 3. Follow the run (runId from step 2); outcomes show PUBLISHED / DUPLICATE / IGNORED
curl -H "$AUTH" "localhost:18101/api/v1/simulator/runs/<runId>"
```

Then open Kafka UI (http://localhost:18080) and look at `disruptions.raw` (keyed by impact key)
and `bookings.itinerary`. More requests, including webhook payloads, are in
[http/ingestion.http](http/ingestion.http).

| Scenario | What happens |
|---|---|
| `storm-closes-airport` | Weather warning re-issued 4 times, FCO closed for 6 h (3 re-issues), AZ0203 delayed 4 h, AF1404 cancelled, LH0232 delayed 3 h |
| `flight-delay-cascade` | BA0548 slips 45 min, then 2 h, then 3 h 30; an on-time report for another flight is filtered out |
| `supplier-closure` | Colosseum tour operator strikes for 48 h; Barcelona coach company down for 6 h |

Feed webhooks: `POST /api/v1/feeds/{flight-status|weather-alerts|supplier-status}`.
202 = published, 200 = duplicate or nothing to act on, 400 = malformed (with the reason),
503 + `Retry-After` = event bus unavailable, retry.

## Try it: see which bookings are hit

With bookings seeded and the storm played (above), the impact engine has already matched every
alert against every booking:

```bash
# Alert episodes: 10 storm alerts fold into 5 episodes (alertCount shows the re-issues)
curl -H "$AUTH" localhost:18102/api/v1/impact/episodes

# How many trips are watched under an airport
curl -H "$AUTH" "localhost:18102/api/v1/impact/index/LOC:FCO?limit=5"
```

In Kafka UI, `bookings.impacted` holds one record per booking hit, keyed by booking id. Each
record lists the affected items: DIRECT (the flight itself), or KNOCK_ON (the coach, hotel
check-in or tour the traveller can no longer reach). Each also has a 0-100 severity score and
the rules that produced it. Re-issued warnings add nothing; an escalation (the delay grows by 30
min or more, the level rises, or the closure is extended) produces a fresh assessment.
More requests: [http/impact-engine.http](http/impact-engine.http).

```mermaid
flowchart LR
    b[bookings.itinerary<br/>key bookingId] --> bi[BookingIndexer]
    bi -- "repartition by impact key<br/>(same hash as disruptions.raw)" --> bw[BookingIndexWriter]
    d[disruptions.raw<br/>key impact key] --> p[DisruptionParser]
    p -- invalid --> dlt[disruptions.raw.DLT]
    p -- valid --> da[DisruptionAssessor]
    bw <--> s[(booking-index<br/>alert-episodes)]
    da <--> s
    bw --> out[bookings.impacted<br/>key bookingId]
    da --> out
```

## Try it: rebook, with a full undo when a supplier fails

The rebooking orchestrator turns every `bookings.impacted` record into a saga. It finds
alternatives, places holds, confirms them, and cancels the originals only once every new item
is confirmed. With the trips seeded and an alert played (above), the sagas have already run:

```bash
# Latest sagas: REBOOKED, NO_ACTION_NEEDED (the trip still works), or waiting for an agent
curl -H "$AUTH" "localhost:18103/api/v1/sagas?limit=20"

# One saga: the plan per item (RESCHEDULED / REPLACED / CANCELLED / UNCHANGED), holds, decision
curl -H "$AUTH" "localhost:18103/api/v1/sagas/<sagaId>"
```

**Approval gate.** A plan that cancels an item, or changes more than 3, waits for a person before
anything is held: supplier holds expire after 15 minutes and an agent may take longer. Approval
starts the holds; rejection leaves the trip untouched. Later impacts on the same booking queue
behind it.

```bash
curl -H "$AUTH" "localhost:18103/api/v1/sagas?status=AWAITING_APPROVAL"
curl -H "$AUTH" -X POST localhost:18103/api/v1/sagas/<sagaId>/approve      -H 'Content-Type: application/json' -d '{"note":"customer agreed"}'
```

**Chaos: watch a compensation.** Make tour holds fail while searches keep working, then delay a
flight:

```bash
curl -H "$AUTH" -X PUT localhost:18104/api/v1/chaos/tour -H 'Content-Type: application/json'      -d '{"outage":true,"operations":["hold"]}'

curl -X POST localhost:18101/api/v1/feeds/flight-status -H 'Content-Type: application/json' -d '{
  "updateId":"chaos-1","flightNumber":"AF 1148","origin":"CDG","destination":"BCN",
  "scheduledDeparture":"<today>T20:00:00Z","estimatedDeparture":"<tomorrow>T00:00:00Z",
  "status":"DELAYED","reportedAt":"<now>"}'

curl -H "$AUTH" "localhost:18103/api/v1/sagas?status=COMPENSATED"   # outcome ROLLED_BACK, failedStep HOLD_TOUR
curl -H "$AUTH" localhost:18104/actuator/circuitbreakers             # tour OPEN; hotel, guide, coach CLOSED
curl -H "$AUTH" -X DELETE localhost:18104/api/v1/chaos               # clear faults, close breakers
```

Each saga holds the hotel, then fails on the tour. The orchestrator retries 3 times, honouring
the breaker's `Retry-After`, then releases the hotel hold. No original reservation is touched.
Trips that did not need a new tour are rebooked as usual. In Kafka UI, `rebooking.saga.progress`
shows every step and `rebooking.outcomes` has one record per saga.

Measured on a laptop: one delay alert hit 42 trips, including 20 full rebookings with real hold,
confirm and cancel calls. From alert ingestion to decision took **p50 0.76 s, p95 0.98 s**.
The SLO metric is `trippulse.rebooking.decision.latency` on `/actuator/prometheus`. More
requests: [http/rebooking-orchestrator.http](http/rebooking-orchestrator.http),
[http/supplier-adapters.http](http/supplier-adapters.http).

```mermaid
stateDiagram-v2
    [*] --> FIND_ALTERNATIVES
    FIND_ALTERNATIVES --> COMPLETED: nothing to change
    FIND_ALTERNATIVES --> AWAITING_APPROVAL: cancels an item or > 3 changes
    FIND_ALTERNATIVES --> HOLD_ALL
    AWAITING_APPROVAL --> HOLD_ALL: approve
    AWAITING_APPROVAL --> REJECTED: reject (nothing changed)
    HOLD_ALL --> CONFIRM_ALL
    CONFIRM_ALL --> COMPLETED: confirm all, then cancel originals
    HOLD_ALL --> COMPENSATING: step failed after retries
    CONFIRM_ALL --> COMPENSATING
    COMPENSATING --> ROLLED_BACK: holds released in reverse
    COMPENSATING --> FAILED: an original was already cancelled (manual review)
```

## Try it: customer messages and agent summaries

The AI communication service reads every `rebooking.outcomes` record. For each outcome it writes
two things: a customer email in the customer's language, and a short summary for the travel
agent. It stores both, then publishes them to `comms.generated`. Outcomes where nothing changed
(`NO_ACTION_NEEDED`) get no message. With the sagas above already run:

```bash
# Which LLM is in use, and the state of its circuit breaker
curl -H "$AUTH" localhost:18105/api/v1/communications/llm

# Latest messages, or those for one booking
curl -H "$AUTH" "localhost:18105/api/v1/communications?limit=20"
curl -H "$AUTH" "localhost:18105/api/v1/communications?bookingId=BK-00279"

# Counts by mode, fallback reason, guardrail rule and outcome
curl -H "$AUTH" localhost:18105/api/v1/communications/stats

# Dry run: the fact sheet the LLM would see, and the message it would get. Nothing is stored.
# (sample body in http/ai-communication.http)
curl -H "$AUTH" -X POST localhost:18105/api/v1/communications/preview -H 'Content-Type: application/json' -d @outcome.json
```

**No API key needed.** The default provider is `none`, so every message comes from a fixed
template with `fallbackReason: LLM_DISABLED`. The templates cover English, Spanish, German,
French and Italian, and every template passes the same guardrails as LLM output. Here is a
real customer email from the storm run:

```text
Dear Grace,

Your trip is affected by a flight delay from 2026-12-07 16:00 UTC until 2026-12-07 19:30 UTC.

To keep your trip on track, we have made these changes, all confirmed with the suppliers:
- Coach: Fiumicino airport transfer, 2026-12-08 03:00 UTC to 2026-12-08 04:00 UTC (confirmation CNF-C-E34DB254E9)
- Hotel: Navona Suites, 2026-12-08 02:30 UTC to 2026-12-10 10:00 UTC (confirmation CNF-H-A7F8C7F039)
```

The agent summary for the same booking reads
`REBOOKED: booking BK-00279, flight delay (critical severity)`, with risk flags
`NEW_TIME_DIFFERS` and `CRITICAL_SEVERITY`. Code computes the risk flags; the LLM never does.

**Use Claude (or another LLM).** Put these in `.env` (never commit a real key), then run
`docker compose up -d ai-communication-service`:

```bash
TRIPPULSE_LLM_PROVIDER=anthropic   # or openai, ollama
ANTHROPIC_API_KEY=sk-ant-...
ANTHROPIC_MODEL=claude-opus-5-5
```

The model sees only a fact sheet built from the outcome, and it must answer in a fixed JSON
shape. Before a draft is used, code checks it against rules that do not depend on the LLM:
- every number, clock time and confirmation reference must appear in the facts;
- no prices, refunds, vouchers or compensation, in any of the 5 languages;
- no phone numbers, emails or links;
- no claim that the trip changed unless the outcome is `REBOOKED`;
- the customer's name and every new arrangement must be mentioned.

A draft that breaks any rule is thrown away and the template is sent instead. The rule that
failed is recorded (`fallbackReason: GUARDRAIL_VIOLATION`, `guardrailViolations: [...]`). A
timeout (30 s), an LLM error, unparseable output or an open circuit breaker also fall back to
the template. The customer always gets a message.

Measured on the storm plus chaos runs: `rebooking.outcomes` held 3394 records. Of these, 2490
were `NO_ACTION_NEEDED` and were skipped. The other 904 each got exactly one message: 895
`REBOOKED`, 8 `ROLLED_BACK` and 1 `REJECTED`, written in en, it, de, fr and es. The
`rebooking.outcomes.DLT` topic stayed empty. A replayed outcome is not drafted again: the stored
message is republished with the same `messageId`.

```mermaid
flowchart LR
    O[rebooking.outcomes] --> S{NO_ACTION_NEEDED?}
    S -- yes --> X[skip]
    S -- no --> D{already stored?}
    D -- yes --> P
    D -- no --> F[fact sheet]
    F --> L{LLM enabled and breaker closed?}
    L -- no --> T[template]
    L -- yes --> M[LLM draft, JSON] --> G{guardrails pass?}
    G -- yes --> W[LLM message]
    G -- no --> T
    W --> DB[(Postgres log)]
    T --> DB
    DB --> P[comms.generated]
```

## Try it: the live ops dashboard

Open <http://localhost:18106> and sign in as `agent` or `admin` (passwords from `.env`). The page
shows a map of the airports with open disruptions, KPIs, the disruption list, the affected
bookings and, for a selected booking, every saga with its steps, its outcome and the customer
message. It stays live over a STOMP WebSocket: one snapshot on connect, then numbered deltas every
250 ms; a gap in the numbers makes the page fetch a fresh snapshot.

The dashboard reads Kafka, not the other services' databases: on start it replays the last 24
hours of the five topics into memory. On the demo stack it rebuilt 298 bookings and 4 disruptions
in a few seconds. During a 75-second storm a STOMP client counted 60 deltas carrying 2,585
entities (at most 139 in one frame) across versions 19161 to 22723, with no gap.

Overrides go through the dashboard, which passes the caller's token on to the orchestrator:

```bash
SAGA=<a saga id from the snapshot or the page>
curl -s -H "$AUTH" localhost:18106/api/v1/ops/snapshot | head -c 400; echo
curl -s -X POST -H "$AUTH" -H 'Content-Type: application/json'   localhost:18106/api/v1/ops/sagas/$SAGA/approve -d '{"note":"customer agreed"}'
curl -si -X POST -H "$AUTH" -H 'Content-Type: application/json'   localhost:18106/api/v1/ops/sagas/$SAGA/retry -d '{"note":"supplier is back"}'
```

- **Approve / reject** a saga that is `AWAITING_APPROVAL` (200, or 409 if it moved on).
- **Retry** a finished saga as a new round. A retry answers 201 with
  `Location: /api/v1/ops/sagas/{newSagaId}`; the old saga shows `supersededBy`, and a second retry
  of the same saga answers 409 naming the round that already exists. In the demo, after a tour
  supplier outage, a retried saga was rebooked in about 0.4 s.

| Who | Sees the dashboard | Approve / reject | Retry `COMPENSATED` or `REJECTED` (SAFE) | Retry `FAILED` (NEEDS_REVIEW) | Seed data, scenarios, chaos, metrics |
|---|---|---|---|---|---|
| agent | ✅ | ✅ | ✅ | ❌ | ❌ |
| admin | ✅ | ✅ | ✅ | ✅ | ✅ |

The page shows only the buttons the signed-in role may use; the services enforce the same rules.
[`http/ops-dashboard.http`](http/ops-dashboard.http) has every request. When a token expires the
socket closes with code 4401 and the page asks for a new sign-in.

## Observability: follow one disruption through six services

Open Grafana at <http://localhost:13000>. The **TripPulse / Overview** dashboard opens first:

- **Headline**: decision p95, share within 2 s, sagas started, rebooked, LLM messages, services up.
- **Pipeline**: feed messages in, bookings impacted by severity, saga outcomes, decision latency
  (p50 / p95 / p99, with exemplars), share of decisions within 2 s, impact assessment latency.
- **Where the time goes**: saga step and supplier call p95, supplier circuit breakers, Kafka
  consumer lag, outbox lag, customer messages by mode (LLM or template).
- **Runtime and traces**: HTTP 5xx ratio, heap after GC, CPU, and the slowest recent traces.

**TripPulse / Service** goes into one service: HTTP routes, Kafka listeners and lag, JVM, database
pool, Redis, and recent traces.

Every service sends its spans to Tempo, and the trace context travels on every Kafka record, through
the Streams topology, the saga's thread pool and the outbox. One trace therefore shows a disruption
end to end: the feed request, the impact assessment, the saga, each supplier call, the outcome
event and the customer message. To see one, click a dot (an exemplar) on the decision-latency panel,
or open **Explore → Tempo** and search, for example `{ resource.service.name = "supplier-adapters" }`.
The **service graph** (Explore → Tempo → Service graph) is drawn from the spans.

Prometheus (<http://localhost:19090>) holds the **SLO and alert rules**: 95 % of decisions within
2 s, watched by two burn-rate alerts (fast: 1 h and 5 m windows; slow: 6 h and 30 m), and 11
cause-oriented alerts (service down, Streams threads dead, outbox backlog, consumer lag, supplier
circuit open, LLM falling back to templates, heap pressure and more). Every alert has a unit test:

```bash
docker run --rm -v "$PWD/infra/observability/prometheus:/w" --entrypoint promtool \
  prom/prometheus:v3.16.0 test rules /w/tests/alerts.test.yml
```

The dashboards are generated: edit `infra/observability/grafana/build_dashboards.py`, then run it
(CI checks the JSON matches). See [ADR 0013](docs/adr/0013-observability-tracing-and-slo.md).

## Load test: a storm against the 2-second target

```bash
# A fresh stack (a second run on the same data starts no sagas: the demo flights are already delayed)
docker compose down -v
TRACING_SAMPLING_PROBABILITY=0.1 docker compose up -d --wait
docker compose --profile loadtest run --rm k6

# On a laptop with 8 GB or less: only what the decision needs, no tracing
TRACING_SAMPLING_PROBABILITY=0 docker compose up -d --wait kafka schema-registry postgres redis \
  prometheus ops-dashboard ingestion-service impact-engine supplier-adapters rebooking-orchestrator
docker compose --profile loadtest run --rm --no-deps k6
```

For 2 minutes, k6 sends 25 partner webhooks per second (10 % re-sends) and, every 20 seconds, a real
delay on a demo flight that hits about 125 of the 1,000 seeded bookings. When the sagas have
finished, it reads the orchestrator's decision-latency histogram from Prometheus and checks this
run's decisions against the SLO. Settings such as `DURATION`, `FEED_RATE`, `BOOKINGS` and
`SUPPLIER_LATENCY_MS` can be changed with `-e NAME=value`. The run also shows up live on the Grafana
overview.

**Results: the 2-second target is not met yet.** On the development laptop (7.4 GB RAM, Docker VM
3.5 GB), the decision-path run gave:

| Sagas | Decision p50 | p95 | Within 2 s | Peak decisions/s | Feed p95 |
|---|---|---|---|---|---|
| 870 | 3.9 s | 25 s | 24 % | 15.9 | 216 ms |

With the whole stack running, the VM ran out of memory and the median rose to 33 s. Without that,
throughput stops at about 16 decisions per second, so a wave of about 125 sagas takes 8 s to clear.
Allowing 128 concurrent sagas instead of 32 did not raise it, which points to contention on a shared
resource (database connections, the supplier HTTP path or the Kafka broker). The four runs and the
next steps are in [ADR 0014](docs/adr/0014-load-testing-with-k6.md).

## Deploy to Kubernetes

`deploy/helm/trippulse` deploys the six services. Kafka, Schema Registry, PostgreSQL, Redis and the
monitoring stack are expected to exist already, for example from Strimzi, CloudNativePG, a Redis
chart and kube-prometheus-stack. Create the Secrets, then install:

```bash
kubectl create namespace trippulse
# One database password per service that has a database (key = service name)
kubectl -n trippulse create secret generic trippulse-postgres \
  --from-literal=rebooking-orchestrator='...' --from-literal=ai-communication-service='...'
kubectl -n trippulse create secret generic trippulse-dashboard-users \
  --from-literal=agent-password='...' --from-literal=admin-password='...'
# The dashboard's token signing key, shared by its replicas (PKCS#8 PEM)
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out signing-key.pem
kubectl -n trippulse create secret generic trippulse-signing-key --from-file=signing-key.pem
# Optional, for llm.provider=anthropic or openai
kubectl -n trippulse create secret generic trippulse-llm --from-literal=anthropic-api-key='...'

helm install trippulse deploy/helm/trippulse -n trippulse \
  -f deploy/helm/trippulse/ci/production-values.yaml   # a starting point: set your own addresses
helm test trippulse -n trippulse
```

What the chart does:

- **Impact engine as a StatefulSet** with a volume per pod, so a restarted pod keeps its Kafka
  Streams state, and a standby replica of every store for fast failover.
- **Rolling updates without lost work**: one extra pod at a time, disruption budgets, a `preStop`
  pause so traffic drains before Spring's graceful shutdown.
- **Hardened pods**: non-root user 10001, read-only root filesystem, all capabilities dropped,
  no service account token.
- **Secrets by reference only**; rendering fails if several dashboard replicas would run without a
  shared signing key, or an LLM provider is set without a key.
- **Optional**: CPU autoscaling, an Ingress (feeds and dashboard only), NetworkPolicies, and a
  ServiceMonitor, PrometheusRule and Grafana dashboards for the Prometheus Operator.

CI runs `helm lint`, 32 helm-unittest cases and kubeconform on the rendered output. See
[ADR 0015](docs/adr/0015-kubernetes-deployment-with-helm.md).

## Domain model

```
Disruption ── scope: ImpactKey ──┐          Booking
  type, alert level, window,     │            └── ItineraryItem (sealed)
  delay                          │                  FlightSegment | HotelStay | TourSlot
                                 ▼                  GuideAssignment | CoachTransfer
                 ImpactKey: FLT:BA0117:2026-12-07 | LOC:FCO | SUP:HTL-ROMA-01
                                 │
               ImpactAnalyzer.assess(disruption, booking, now)
                                 ▼
        ImpactAssessment: affected items (DIRECT / KNOCK_ON) + SeverityScore (0-100, band, factors)
```

Example from the tests: BA117 London to Rome is delayed by 3 hours. The flight is hit **directly**.
The 13:00 airport coach, the 15:00 hotel check-in and the 16:00 Colosseum tour are hit as
**knock-on** effects, because they start before the delayed arrival plus a 90-minute connection
buffer. Severity is 88 (CRITICAL), with each point explained.

## Event contracts

| Topic | Key | Value schema |
|---|---|---|
| `disruptions.raw` | impact key | `DisruptionEvent` |
| `bookings.itinerary` (compacted) | bookingId | `BookingItinerary` |
| `bookings.impacted` | bookingId | `ImpactedBooking` |
| `rebooking.saga.progress` | bookingId | `SagaProgressEvent` |
| `rebooking.outcomes` | bookingId | `RebookingOutcome` |
| `comms.generated` | bookingId | `CommunicationGenerated` |
| `*.DLT` | original key | original value + diagnostic headers |

Schema Registry enforces BACKWARD compatibility, and `SchemaCompatibilityTest` enforces it at build
time against the snapshots in `trippulse-contracts/src/test/resources/schema-baseline`. After a
deliberate, compatible schema change, refresh the snapshots:

```bash
./mvnw test -pl trippulse-contracts -am -Dtest=SchemaCompatibilityTest \
  -Dsurefire.failIfNoSpecifiedTests=false -Dtrippulse.schemas.updateBaseline=true
```

## Key design decisions

- [ADR 0001](docs/adr/0001-hexagonal-architecture-and-module-layout.md): hexagonal architecture and module layout
- [ADR 0002](docs/adr/0002-avro-schema-registry-backward-compatibility.md): Avro and Schema Registry, BACKWARD compatibility
- [ADR 0003](docs/adr/0003-kafka-kraft-and-topic-design.md): Kafka KRaft and topic design
- [ADR 0004](docs/adr/0004-impact-keys-and-severity-scoring.md): impact keys and rule-based severity scoring
- [ADR 0005](docs/adr/0005-database-per-service-and-redis-usage.md): database per service; what Redis is for
- [ADR 0006](docs/adr/0006-ingestion-edge-design.md): ingestion edge: one pipeline, deterministic ids, fail-open replay guard
- [ADR 0007](docs/adr/0007-impact-engine-topology.md): impact engine: two-way join on a co-partitioned booking index, alert episodes, exactly-once
- [ADR 0008](docs/adr/0008-rebooking-saga-and-outbox.md): rebooking: orchestrated saga, transactional outbox, per-booking ordering, approval gate
- [ADR 0009](docs/adr/0009-supplier-adapters-and-resilience4j.md): supplier adapters: one API, per-type Resilience4j, built-in chaos
- [ADR 0010](docs/adr/0010-ai-communication-guardrails-and-fallback.md): AI communication: facts-only prompts, deterministic guardrails, a template that always works
- [ADR 0011](docs/adr/0011-ops-dashboard-live-projection-and-overrides.md): ops dashboard: in-memory projection from Kafka, STOMP snapshot + deltas, overrides and retry through the orchestrator
- [ADR 0012](docs/adr/0012-jwt-security-and-roles.md): security: RS256 JWTs issued by the dashboard, verified by every service; roles agent and admin
- [ADR 0013](docs/adr/0013-observability-tracing-and-slo.md): observability: one trace per disruption, histogram metrics, an SLO on decision latency with burn-rate alerts
- [ADR 0014](docs/adr/0014-load-testing-with-k6.md): load testing: k6 storms measured end to end from Prometheus, not from HTTP response times
- [ADR 0015](docs/adr/0015-kubernetes-deployment-with-helm.md): Kubernetes: one Helm chart for the six services, StatefulSet for the Streams state, platform services brought in

## Roadmap

1. ✅ Domain model, Avro schemas, Docker Compose infrastructure
2. ✅ ingestion-service and scenario simulator
3. ✅ impact-engine (Kafka Streams) with topology tests
4. ✅ Saga orchestrator, supplier adapters, compensation
5. ✅ Spring AI communication service
6. ✅ Ops dashboard over WebSocket, JWT security and roles
7. ✅ Observability (traces, metrics, SLO alerts, dashboards), load test, Helm chart
