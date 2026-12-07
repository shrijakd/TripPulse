package com.trippulse.comms;

import com.trippulse.comms.domain.ChangeAction;
import com.trippulse.comms.domain.Customer;
import com.trippulse.comms.domain.Draft;
import com.trippulse.comms.domain.ItemChange;
import com.trippulse.comms.domain.OutcomeFacts;
import com.trippulse.comms.domain.OutcomeStatus;
import com.trippulse.comms.domain.Window;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** One Rome trip hit by a flight delay, in every outcome the saga can reach. */
public final class TestFacts {

    public static final Instant T0 = Instant.parse("2026-12-07T10:00:00Z");
    public static final String BOOKING = "BK-20419";
    public static final String HOTEL_REF = "CNF-HTL-7Q2M9X4K1D";
    public static final String TOUR_REF = "CNF-TOR-3B8N5V2C6L";

    private TestFacts() {
    }

    public static OutcomeFacts outcome(OutcomeStatus status) {
        return outcome(status, "en");
    }

    public static OutcomeFacts outcome(OutcomeStatus status, String language) {
        return outcome("out-" + status.name().toLowerCase(), status, language);
    }

    public static OutcomeFacts outcome(String outcomeId, OutcomeStatus status, String language) {
        boolean failed = status == OutcomeStatus.ROLLED_BACK || status == OutcomeStatus.MANUAL_REVIEW;
        return new OutcomeFacts(
                outcomeId,
                "saga-7f3e",
                BOOKING,
                "imp-91",
                "dis-4411",
                "FLIGHT_DELAY",
                "FLT:AZ0204:2026-12-07",
                window(T0, Duration.ofHours(3)),
                "HIGH",
                status,
                new Customer("CU-77", "Giulia Rossi", language),
                changes(),
                failed ? "HOLD_TOUR" : null,
                failed ? "SupplierUnavailableException: tour hold returned 503 from "
                        + "\"http://supplier-adapters:8080/api/v1/holds\"" : null,
                T0.minusSeconds(2),
                T0.plusSeconds(1));
    }

    public static List<ItemChange> changes() {
        return List.of(
                new ItemChange("H1", "HOTEL", ChangeAction.REPLACED, "HOTEL-ROMA-3", "Hotel Aurora",
                        window(T0.plus(Duration.ofHours(4)), Duration.ofHours(18)),
                        "HOTEL-ROMA-8", "Hotel Bellavista",
                        window(T0.plus(Duration.ofHours(4)), Duration.ofHours(18)), HOTEL_REF),
                new ItemChange("T1", "TOUR", ChangeAction.RESCHEDULED, "TOUR-ROMA-1", "Vatican Museums",
                        window(T0.plus(Duration.ofHours(6)), Duration.ofHours(2)),
                        "TOUR-ROMA-1", "Vatican Museums",
                        window(T0.plus(Duration.ofHours(26)), Duration.ofHours(2)), TOUR_REF),
                new ItemChange("C1", "COACH", ChangeAction.UNCHANGED, "COACH-ROMA-2", "Airport transfer",
                        window(T0.plus(Duration.ofHours(3)), Duration.ofHours(1)),
                        null, null, null, null));
    }

    /** A good LLM-style draft for the REBOOKED outcome in English: passes every guardrail. */
    public static Draft goodRebookedDraft() {
        return new Draft(
                "Your Rome trip " + BOOKING + " has been updated",
                """
                Dear Giulia,

                Your flight on 2026-12-07 is delayed (from 2026-12-07 10:00 UTC until 2026-12-07 13:00 UTC), \
                so we have rearranged two parts of your trip and confirmed them with the suppliers:

                - Hotel: Hotel Bellavista, 2026-12-07 14:00 UTC to 2026-12-08 08:00 UTC (confirmation %s)
                - Tour: Vatican Museums now runs 2026-12-08 12:00 UTC to 2026-12-08 14:00 UTC (confirmation %s)

                Your airport transfer stays as booked. If you have any questions, just reply to this message.
                """.formatted(HOTEL_REF, TOUR_REF),
                "BK-20419 rebooked after AZ0204 delay",
                "Hotel Aurora was replaced by Hotel Bellavista and the Vatican Museums tour moved to "
                        + "2026-12-08 12:00 UTC. Both are confirmed; the airport transfer is unchanged.",
                List.of("Check that the customer received both confirmation references."));
    }

    public static Window window(Instant start, Duration length) {
        return new Window(start, start.plus(length));
    }
}
