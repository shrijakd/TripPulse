# ADR 0005: Database per service; what Redis is for

- Status: Accepted
- Date: 2026-12-07

## Postgres

Each stateful service gets its own database and login role: `trippulse_orchestrator` (saga state
and outbox), `trippulse_comms` (message log), `trippulse_ops` (dashboard users and audit of manual
overrides). Locally they share one PostgreSQL 16 container to save memory. Each service runs its
own Flyway migrations and cannot read another service's tables. Cross-service data flows only
through Kafka events.

## Redis

Redis holds short-lived coordination state, never the source of truth:

- **Idempotency keys**: `SET key NX EX <ttl>` before handling a record. A duplicate delivery
  finds the key and is skipped.
- **Distributed locks**: one saga per booking at a time, across orchestrator instances.
- **Caches**: supplier availability lookups.

It runs with `maxmemory-policy noeviction`. Under memory pressure Redis refuses writes (the
consumer retries, which is visible) instead of silently evicting an idempotency key (which would
cause a duplicate rebooking, which is invisible). Every key has a TTL, so memory stays bounded.
AOF persistence keeps keys across restarts.

The saga's own state transitions are guarded by the Postgres row (optimistic locking). The Redis
key is a fast first line of defence, not the only one.
