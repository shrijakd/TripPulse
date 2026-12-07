# ADR 0007: Impact engine: a two-way join on a co-partitioned booking index

- Status: Accepted
- Date: 2026-12-07

## Context

The impact engine has to answer "which bookings does this alert hit?" for every alert, in under
2 s at p95 and with exactly-once results. Three facts shape the design:

1. Alerts are keyed by **impact key** (`FLT:…`, `LOC:…`, `SUP:…`). Bookings are keyed by
   **bookingId**, and one booking is reachable through ten or so impact keys.
2. Alerts are noisy: the same storm warning arrives every 15 minutes, and a delay is re-estimated
   many times.
3. Order is not guaranteed between the two streams. A booking can be made *during* a closure,
   after the closure alert has gone by.

## Decisions

**1. Build our own booking index instead of using a KTable join.** The `BookingIndexer` fans each
booking out into one entry per impact key (`impactKey \0 bookingId → BookingItinerary`). It
removes entries for keys the booking no longer exposes, and drops versions older than the one
already indexed. Cancelled and completed trips leave the index.

**2. Co-partition the index with `disruptions.raw` using a custom partitioner.** Index updates go
through an internal repartition topic. `ImpactKeyPartitioner` hashes only the impact-key part of
the composite key, with the same murmur2 the producer uses for `disruptions.raw`. A test checks
this against Kafka's own `BuiltInPartitioner`. The alert and the bookings for `LOC:FCO` therefore
always meet in the same task and the same RocksDB instance. There are no remote lookups and no
global table.

Kafka Streams only enforces co-partitioning for the DSL joins it knows about. This join is
custom, so the engine checks at startup that both input topics have `trippulse.impact.partitions`
partitions, and refuses to start if they don't.

**3. The join goes both ways (Processor API).** A stream-table join only reacts to the stream
side. Here both sides react:
- An alert prefix-scans the index for its impact key (`DisruptionAssessor`).
- A booking update prefix-scans the alert episodes for each of its keys, and is assessed against
  any episode still in effect (`BookingIndexWriter`). A trip booked during an airport closure is
  flagged immediately.

**4. Repeated alerts become episodes, decided on event time.** Episodes are keyed by
`impactKey + type`. An alert opens a new episode, escalates the current one (higher level, delay
+30 min or more, window extended by 30 min or more), merges into it (a re-issue), or is ignored
(a redelivery). Only opening and escalating trigger reassessment. The decision uses the alert's
`ingestedAt`, not processing time, so a backlog or a replay reaches the same decisions as live
processing. Expired episodes are purged by a wall-clock punctuation.

**5. Deterministic impact ids.** `UUIDv3(episodeId : revision : bookingId : bookingVersion)`. Both
join directions produce the same id for the same facts, and so does a replay. The orchestrator
(phase 4) de-duplicates on it.

**6. `exactly_once_v2`.** One transaction covers reading an alert, updating episode and index
state, and writing impacts. Consumers read with `read_committed`. `commit.interval.ms=100` keeps
the transaction cadence well inside the 2 s budget.

**7. Bad input never stops the engine.**
- Alerts the domain rejects (unknown enum symbol, scope not matching its type, key not matching
  its scope) go to `disruptions.raw.DLT` inside the transaction, with a `tp-dlt-reason` header.
- Bytes that cannot be deserialised are copied there by a deserialisation handler.
- Invalid bookings are counted and skipped, because the booking system is where they have to be
  fixed.
- A real bug, one that throws on every attempt, shuts the client down: health goes DOWN and the
  pod restarts. Replacing the thread would just repeat the failure forever.

**8. State formats.** Contract types in state (`BookingItinerary`) stay Avro through Schema
Registry. The engine's own state is versioned JSON DTOs (`EpisodeState`, `BookingKeysState`), not
serialised domain objects, so the domain can change without breaking changelog restores.

## Consequences

- The index stores a copy of each booking per impact key, about 10 copies per booking. At 20k
  bookings that is roughly 200k small RocksDB entries, which is fine. Past a few million bookings
  per instance, store only booking ids in the index and fetch bookings from a co-partitioned or
  global store.
- A booking's index entries are updated asynchronously through the repartition topic. An alert can
  briefly see the previous version of a booking. The next version is reassessed by the booking
  path, so the result converges.
- Interactive queries (`/api/v1/impact/...`) answer from local state only. With several instances,
  a caller has to fan out to all of them, or use Streams metadata to route.
- The deserialisation-handler DLT write is not part of the transaction. After a crash a poison
  record may be dead-lettered twice; original topic, partition and offset headers make that
  visible.
