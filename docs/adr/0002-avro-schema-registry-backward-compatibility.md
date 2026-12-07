# ADR 0002: Avro + Schema Registry with BACKWARD compatibility

- Status: Accepted
- Date: 2026-12-07

## Context

Six services evolve independently and exchange events through Kafka, with topics kept for up to
14 days. A producer must be able to change an event without breaking consumers that have not been
redeployed yet, and a consumer must be able to replay old data.

## Decision

- **Avro** for all event values (compact binary, rich schema evolution rules, code generation).
  Keys are plain strings (bookingId or impact key) so partitioning stays readable.
- **Confluent Schema Registry** with global compatibility **BACKWARD**. Upgrade order: consumers
  first, then producers.
- **Evolution rules**: every new field has a default. Enums that external feeds may extend
  (`DisruptionType`, `ItemType`, `DisruptionSource`) declare an `UNKNOWN` default, so an old
  consumer reads a new symbol as `UNKNOWN` and dead-letters it instead of crashing.
- **Two guards.** `SchemaCompatibilityTest` checks each schema against a committed baseline at
  build time. The registry rejects incompatible registrations at runtime.
- **Cross-cutting metadata in headers** (`traceparent`, idempotency key, correlation id), not in
  payloads.
- Avro is pinned to 1.11.5, the version Confluent 7.9.x serializers are built against.

## Alternatives considered

- **JSON Schema / plain JSON**: easier to read in tools, but bigger messages, weaker evolution
  guarantees, and nothing checks compatibility at build time.
- **Protobuf**: equally strong. Avro was chosen for its first-class Kafka Streams serde and
  Schema Registry tooling.

## Consequences

- Removing a field or adding one without a default fails the build.
- Local development needs the registry container. Tests use `MockSchemaRegistryClient`.
