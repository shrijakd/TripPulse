package com.trippulse.comms.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** Half-open interval [start, end) in UTC, as in the Avro TimeWindow. */
public record Window(Instant start, Instant end) {

    public Window {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (end.isBefore(start)) {
            throw new IllegalArgumentException("window ends before it starts: " + start + " .. " + end);
        }
    }

    public Duration length() {
        return Duration.between(start, end);
    }
}
