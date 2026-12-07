# ADR 0003: Kafka in KRaft mode and topic design

- Status: Accepted
- Date: 2026-12-07

## Decision

**KRaft, no ZooKeeper.** Kafka 3.9 runs its metadata quorum on Raft. Locally a single node acts
as both broker and controller. The Helm chart (phase 7) runs 3 controllers and 3 brokers with
`replication.factor=3` and `min.insync.replicas=2`.

**Topics are created explicitly** from `infra/kafka/topics.conf`, and broker auto-creation is
disabled, so a typo in a topic name fails loudly. `TopicsTest` keeps that file in sync with
`Topics.java`.

| Topic | Key | Partitions | Cleanup | Why |
|---|---|---|---|---|
| `disruptions.raw` | impact key | 12 | delete 7d | All alerts for one flight/location/supplier stay in order on one partition |
| `bookings.itinerary` | bookingId | 12 | **compact** | Latest booking state; the impact engine rebuilds its KTable from it |
| `bookings.impacted` | bookingId | 12 | delete 7d | One saga worker handles a booking at a time, in order |
| `rebooking.saga.progress` | bookingId | 12 | delete 3d | Dashboard feed |
| `rebooking.outcomes` | bookingId | 12 | delete 7d | Input to AI comms |
| `comms.generated` | bookingId | 6 | delete 7d | Low volume |
| `*.DLT` | original key | 3 | delete 14d | Time for a human to inspect and replay |

**Co-partitioning**: the impact engine joins `disruptions.raw` with bookings re-keyed by impact
key, so both inputs to the join need the same partition count (12).

**Exactly-once**: the broker runs with a transaction state log (RF 1 locally) so Kafka Streams
can use `processing.guarantee=exactly_once_v2`.

## Consequences

- 12 partitions caps each consumer group at 12 active instances. That is more than enough for the
  5,000 events/minute target (about 83/s), with headroom.
- Changing a partition count later changes key-to-partition mapping. It needs a planned migration.
