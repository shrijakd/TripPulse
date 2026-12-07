# ADR 0004: Impact keys and rule-based severity scoring

- Status: Accepted
- Date: 2026-12-07

## Context

The impact engine must find, within milliseconds, every booking a disruption touches, out of
potentially millions. It must also rank them so the most urgent get rebooked first.

## Decision: impact keys

Each disruption has exactly one scope, written as a canonical string:
`FLT:BA0117:2026-12-07`, `LOC:FCO`, or `SUP:HTL-ROMA-01`. Each itinerary item exposes every key it
can be hit through (a flight: its flight key, both airports and its airline). The engine indexes
bookings by key, so matching is a key lookup and a Kafka Streams join, not a scan.

- Flight numbers are canonicalised (`ba 117` becomes `BA0117`) because they are a join key.
- Flight dates are the **UTC** date of scheduled departure on both sides.
- Locations are normalised to IATA metro codes. That is coarse, so each disruption type declares
  which item types it can hit directly. An airport closure hits flights, not hotels in the same
  city.

Matching then runs in two passes (`ImpactAnalyzer`):
1. **Direct**: the key matches, the type applies and the timing overlaps. A flight is hit by an
   airport event only if it departs or lands while the event is in effect.
2. **Knock-on**: for each hit flight, estimate the slip (the delay, 24h for a cancellation, or
   until the airport reopens). Later items that start before the slipped arrival plus a 90-minute
   connection buffer are at risk.

## Decision: severity scoring

A deterministic score from 0 to 100, built from additive rules with a recorded reason for each:
base by type (10 to 45), alert level (0 to 15), affected items by type with knock-on items at half
weight (capped at 30), and urgency (0 to 15). Bands: LOW below 30, MEDIUM below 60, HIGH below 80,
CRITICAL from 80.

**Why rules and not ML:** the score decides whether a saga starts. Operators need to see why, the
same input must always give the same score, and there is no labelled data yet. The factor list
also gives the AI service facts it can cite.

## Consequences

- Weights are a starting point and should be tuned from operational feedback.
- The parts add up to at most 100, so no clamping hides information.
