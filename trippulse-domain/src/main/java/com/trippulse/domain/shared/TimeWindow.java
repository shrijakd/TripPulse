package com.trippulse.domain.shared;

import java.time.Duration;
import java.time.Instant;

/**
 * A half-open time interval [start, end) in UTC.
 *
 * <p>Half-open intervals make back-to-back windows (a tour ending at 12:00 and a disruption
 * starting at 12:00) not overlap, which is the behaviour operators expect.
 */
public record TimeWindow(Instant start, Instant end) {

    public TimeWindow {
        Preconditions.requireNonNull(start, "start");
        Preconditions.requireNonNull(end, "end");
        Preconditions.require(!end.isBefore(start), "window end " + end + " is before start " + start);
    }

    public static TimeWindow of(Instant start, Instant end) {
        return new TimeWindow(start, end);
    }

    public static TimeWindow of(Instant start, Duration length) {
        return new TimeWindow(start, start.plus(length));
    }

    public boolean overlaps(TimeWindow other) {
        if (isInstant() || other.isInstant()) {
            return contains(other.start) || other.contains(start);
        }
        return start.isBefore(other.end) && other.start.isBefore(end);
    }

    /** True if the instant is inside [start, end). A zero-length window contains its own start. */
    public boolean contains(Instant instant) {
        if (isInstant()) {
            return instant.equals(start);
        }
        return !instant.isBefore(start) && instant.isBefore(end);
    }

    public Duration duration() {
        return Duration.between(start, end);
    }

    public TimeWindow shiftedBy(Duration delta) {
        return new TimeWindow(start.plus(delta), end.plus(delta));
    }

    public TimeWindow union(TimeWindow other) {
        return new TimeWindow(
                start.isBefore(other.start) ? start : other.start,
                end.isAfter(other.end) ? end : other.end);
    }

    private boolean isInstant() {
        return start.equals(end);
    }
}
