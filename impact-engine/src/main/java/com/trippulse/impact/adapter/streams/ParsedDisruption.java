package com.trippulse.impact.adapter.streams;

import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.domain.disruption.Disruption;

import java.time.Instant;

/**
 * An incoming alert after validation: either a domain disruption or the reason it was rejected.
 * Lives only between two processors in memory, so it needs no serde.
 */
record ParsedDisruption(DisruptionEvent raw, Disruption disruption, Instant ingestedAt, String error) {

    static ParsedDisruption valid(DisruptionEvent raw, Disruption disruption) {
        return new ParsedDisruption(raw, disruption, raw.getIngestedAt(), null);
    }

    static ParsedDisruption invalid(DisruptionEvent raw, String error) {
        return new ParsedDisruption(raw, null, null, error);
    }

    boolean isValid() {
        return error == null;
    }
}
