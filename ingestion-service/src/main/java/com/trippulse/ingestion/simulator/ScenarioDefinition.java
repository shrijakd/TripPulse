package com.trippulse.ingestion.simulator;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.shared.Preconditions;
import com.trippulse.ingestion.domain.feed.FlightStatusUpdate;
import com.trippulse.ingestion.domain.feed.WeatherAlert;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * A replayable disruption scenario, loaded from {@code src/main/resources/scenarios/*.yml}.
 *
 * <p>Two clocks are involved:
 * <ul>
 *   <li>{@code at} / {@code repeat.every}: when the feed message is <em>emitted</em>, relative to
 *       the run start, in scenario time. The run's speed factor compresses these.</li>
 *   <li>{@code startsIn}, {@code lasts}, {@code closesIn}: when the disruption is <em>in effect</em>,
 *       relative to the demo anchor, in real time. They line up with the seeded bookings.</li>
 * </ul>
 */
public record ScenarioDefinition(String name, String description, List<Step> steps) {

    public ScenarioDefinition {
        Preconditions.requireNonBlank(name, "name");
        description = description == null ? "" : description.strip();
        Preconditions.requireNonNull(steps, "steps");
        Preconditions.require(!steps.isEmpty(), "scenario " + name + " has no steps");
        steps = List.copyOf(steps);
    }

    public int emissionCount() {
        return steps.stream().mapToInt(s -> s.repeat().times()).sum();
    }

    /** One feed message, optionally re-sent several times (as real feeds do). Exactly one payload. */
    public record Step(Duration at, Repeat repeat, FlightStep flight, WeatherStep weather, SupplierStep supplier) {
        public Step {
            at = at == null ? Duration.ZERO : at;
            Preconditions.require(!at.isNegative(), "step 'at' must not be negative");
            repeat = repeat == null ? Repeat.ONCE : repeat;
            long payloads = Stream.of(flight, weather, supplier).filter(Objects::nonNull).count();
            Preconditions.require(payloads == 1, "a step needs exactly one of flight, weather, supplier");
        }
    }

    public record Repeat(int times, Duration every) {
        static final Repeat ONCE = new Repeat(1, Duration.ZERO);

        public Repeat {
            Preconditions.require(times >= 1, "repeat.times must be >= 1");
            every = every == null ? Duration.ZERO : every;
            Preconditions.require(times == 1 || every.isPositive(), "repeat.every must be positive when times > 1");
        }
    }

    /** A status change for a flight in {@link DemoCatalog}. */
    public record FlightStep(String flightNumber, FlightStatusUpdate.Status status, Duration delay) {
        public FlightStep {
            Preconditions.requireNonBlank(flightNumber, "flightNumber");
            Preconditions.requireNonNull(status, "status");
            Preconditions.require(status != FlightStatusUpdate.Status.DELAYED || (delay != null && delay.isPositive()),
                    "a DELAYED flight step needs a positive delay");
        }
    }

    public record WeatherStep(String location, WeatherAlert.Phenomenon phenomenon, WeatherAlert.CapSeverity severity,
                              Duration startsIn, Duration lasts, String headline, Integer windSpeedKph,
                              boolean closesAirport) {
        public WeatherStep {
            Preconditions.requireNonBlank(location, "location");
            Preconditions.requireNonNull(severity, "severity");
            startsIn = startsIn == null ? Duration.ZERO : startsIn;
            Preconditions.require(lasts != null && lasts.isPositive(), "weather 'lasts' must be positive");
        }
    }

    /** A supplier closure. {@code lasts} null means "until further notice". */
    public record SupplierStep(String supplierId, ItemType supplierType, Duration closesIn, Duration lasts,
                               String reason) {
        public SupplierStep {
            Preconditions.requireNonBlank(supplierId, "supplierId");
            Preconditions.requireNonNull(supplierType, "supplierType");
            closesIn = closesIn == null ? Duration.ZERO : closesIn;
            Preconditions.require(lasts == null || lasts.isPositive(), "supplier 'lasts' must be positive");
        }
    }
}
