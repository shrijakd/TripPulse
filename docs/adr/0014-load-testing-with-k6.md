# ADR 0014: Load testing: k6 storms, judged end to end from Prometheus

- Status: Accepted (the target it checks is not yet met; see Results)
- Date: 2026-12-08

## Context

The performance target is a rebooking decision within 2 seconds of the disruption entering
TripPulse. The work behind that decision is asynchronous: an HTTP webhook returns 202 as soon as the
event is on Kafka, and the rest (impact assessment, saga, supplier calls) happens in four other
services. A load tool that only times HTTP responses would report the edge's latency and miss the
part the target is about.

## Decisions

**1. k6, run from Compose.** k6 scripts are plain JavaScript, it models arrival rates (not just
virtual users), and it runs as a container next to the stack:
`docker compose --profile loadtest run --rm k6`. No local install, and the same command works in CI.

**2. Two kinds of traffic at once.**

- *Feeds*: a constant 25 flight-status webhooks per second (by default) for flights nobody booked,
  10 % of them exact re-sends. They load the ingestion edge, the replay guard, Kafka and the impact
  engine without starting sagas, like the bulk of a real feed.
- *Waves*: every 20 seconds, one delay on a demo flight that about an eighth of the 1,000 seeded
  bookings use. Each wave makes the impact engine flag over a hundred bookings at once and the
  orchestrator run a saga for each, against suppliers given 40 ms of latency.

**3. The verdict comes from the system's own histogram, not from k6's timers.** The orchestrator
records every first-round decision in `trippulse_rebooking_decision_latency_seconds` (ADR 0013), from
the moment the triggering event entered TripPulse. The test takes a snapshot of the buckets before
the first wave and another after the last saga has finished, and computes the quantiles from the
difference: exactly this run's decisions, whatever ran before. The thresholds are the SLO:

| Threshold | Target |
|---|---|
| p95 decision latency | < 2 s |
| decisions within 2 s | ≥ 95 % |
| feed webhook p95 | < 200 ms |
| feed errors | < 1 % |

k6 also writes its own metrics to Prometheus (remote write), so the run appears on the Grafana
dashboards next to the services' metrics. This output is deprecated in k6 2.x in favour of
OpenTelemetry; switching is one flag when it goes.

**4. A fresh stack per run.** A flight that is already delayed is not news, so a second run on the
same data starts no sagas. The test checks this and fails with a message saying to run
`docker compose down -v` first.

## Results

**The 2-second target is not met on the development laptop.** The test does what it was built to do:
it measured the gap and showed where the time goes. Four runs on 8 December 2026, on a laptop with
7.4 GB of RAM and 12 logical CPUs (Docker Desktop VM: 3.5 GB, 1 GB swap), suppliers at 40 ms,
waves every 20 s for 2 minutes, each on a freshly wiped stack:

| Run | Set-up | Sagas | Decision p50 | p95 | Within 2 s | Feed p95 | Peak decisions/s |
|---|---|---|---|---|---|---|---|
| 1 | Whole stack (13 containers), 2,000 bookings, 50 feeds/s, every trace kept | — | — | — | — | — | — |
| 2 | Whole stack, 1,000 bookings, 25 feeds/s, 10 % of traces | 870 | 33 s | 88 s | 0 % | 2.4 s | — |
| 3 | Decision path only (no Grafana, Tempo or comms; tracing off), as run 2 | 870 | 3.9 s | 25 s | 24 % | 216 ms | 15.9 |
| 4 | As run 3, 128 concurrent sagas instead of 32 | 762 | 9.4 s | 36 s | 25 % | 480 ms | 16.2 |

What the runs show:

1. **Memory first.** Run 1 exhausted the VM and the Docker engine stopped answering. In run 2 the
   VM's swap was full and Windows had 0.1 GB free: every service stalled for seconds at random
   (Kafka sends took 1.7 to 1.9 s at p95, Prometheus missed scrapes). Removing the containers that are
   not on the decision path (run 3) cut the median from 33 s to 3.9 s.
2. **Then a throughput ceiling of about 16 decisions per second.** A saga takes about 2 s (its steps add
   up to 2.5 s at p95), and 32 run at once: 32 / 2 s = 16 per second. A wave of about 125 sagas
   therefore takes 8 s to clear, and the last sagas of each wave miss the target.
3. **More concurrency does not raise the ceiling.** With 128 sagas at once (run 4), throughput stayed
   at 16 per second and each saga got slower, so a shared resource is saturated, not the semaphore.
   Signs of contention: up to 33 sagas waiting for one of the 20 database connections, a median
   supplier call of 0.26 s measured by the orchestrator against 0.06 s inside supplier-adapters, and
   the Kafka broker using two CPUs. On a machine that also pages memory these cannot be separated
   with confidence, so the default stays at 32.

Next steps, in the order they should be tried:

- Run the same test where memory is not the limit (16 GB, or the Helm chart in a cluster) to get a
  baseline that is not distorted by paging.
- Profile the orchestrator during a wave (JFR) to find the 0.2 s between its supplier client and the
  supplier's handler, and size the database pool against the saga concurrency.
- Search alternatives for a booking's items in parallel instead of one after another: the
  `find_alternatives` step is the longest one.
- If one orchestrator still cannot clear a wave in time, scale out: sagas are partitioned by booking,
  and `bookings.impacted` has 12 partitions.

## Consequences

- The numbers come from one laptop that also pages memory; they show where the limits are, not the
  capacity of a production cluster. The same script runs against a cluster by setting the four URLs.
- The defaults (1,000 bookings, 25 feeds/s) are sized for a laptop; the README gives the command
  for the decision-path-only run. Trace sampling is set per run (`TRACING_SAMPLING_PROBABILITY`).
- Throughput and the SLO are checked together: a run that loads the system but finishes no sagas
  fails.
