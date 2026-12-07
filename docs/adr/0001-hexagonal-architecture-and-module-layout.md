# ADR 0001: Hexagonal architecture and module layout

- Status: Accepted
- Date: 2026-12-07

## Context

TripPulse has six services that share a vocabulary (bookings, disruptions, impact keys, severity),
talk over Kafka and HTTP, and will be swapped between real and mock adapters (supplier APIs, LLM
providers, feeds). Business rules such as "which items does a storm hit?" must be testable without
Kafka, Postgres or Spring.

## Decision

1. **Hexagonal (ports and adapters) inside every service.** Packages per service:
   `domain` (no framework), `application` (use cases and port interfaces), `adapter.in.*`
   (Kafka listeners, REST controllers), `adapter.out.*` (Kafka producers, JPA, Redis, HTTP clients).
   Dependencies only point inward.
2. **`trippulse-domain`, a small shared kernel.** It holds value objects (`FlightNumber`,
   `TimeWindow`, `ImpactKey` ...) and pure policies needed by more than one service
   (`ImpactAnalyzer`, `SeverityScorer`). Plain Java 21, zero dependencies.
3. **`trippulse-contracts` for wire types.** Avro schemas, generated classes, topic names and
   header names. Services depend on contracts, never on each other.
4. **Avro classes never enter the domain.** Each service maps Avro to and from domain types in
   its adapter layer.

## Consequences

- Domain logic is covered by fast unit tests (about 90 tests in under a second).
- A shared kernel creates coupling. It stays small on purpose: only value objects and stateless
  policies. Aggregates with lifecycle (the saga) live inside the service that owns them.
- Mapping code is boilerplate, but a schema change can never silently alter business logic.
