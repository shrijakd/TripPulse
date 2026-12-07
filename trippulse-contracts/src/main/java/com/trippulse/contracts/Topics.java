package com.trippulse.contracts;

import java.util.Set;

/**
 * Every Kafka topic TripPulse owns. The single source of truth for names in Java code.
 *
 * <p>{@code infra/kafka/topics.conf} creates these topics locally, and a test fails the build if
 * the two ever drift apart.
 *
 * <p>Naming: {@code <domain>.<event>}; dead-letter topics append {@code .DLT}, which is also Spring
 * Kafka's default suffix for {@code DeadLetterPublishingRecoverer}.
 */
public final class Topics {

    /** Normalised disruptions. Key: impact key. Value: DisruptionEvent. */
    public static final String DISRUPTIONS_RAW = "disruptions.raw";

    /** Latest booking state, log-compacted. Key: bookingId. Value: BookingItinerary. */
    public static final String BOOKINGS_ITINERARY = "bookings.itinerary";

    /** Bookings hit by a disruption. Key: bookingId. Value: ImpactedBooking. */
    public static final String BOOKINGS_IMPACTED = "bookings.impacted";

    /** Saga step transitions (from the outbox). Key: bookingId. Value: SagaProgressEvent. */
    public static final String SAGA_PROGRESS = "rebooking.saga.progress";

    /** Terminal saga results. Key: bookingId. Value: RebookingOutcome. */
    public static final String REBOOKING_OUTCOMES = "rebooking.outcomes";

    /** Generated customer messages and agent summaries. Key: bookingId. Value: CommunicationGenerated. */
    public static final String COMMS_GENERATED = "comms.generated";

    public static final String DLT_SUFFIX = ".DLT";

    public static final String DISRUPTIONS_RAW_DLT = DISRUPTIONS_RAW + DLT_SUFFIX;
    public static final String BOOKINGS_IMPACTED_DLT = BOOKINGS_IMPACTED + DLT_SUFFIX;
    public static final String REBOOKING_OUTCOMES_DLT = REBOOKING_OUTCOMES + DLT_SUFFIX;

    public static final Set<String> ALL = Set.of(
            DISRUPTIONS_RAW, BOOKINGS_ITINERARY, BOOKINGS_IMPACTED, SAGA_PROGRESS, REBOOKING_OUTCOMES,
            COMMS_GENERATED, DISRUPTIONS_RAW_DLT, BOOKINGS_IMPACTED_DLT, REBOOKING_OUTCOMES_DLT);

    private Topics() {
    }

    public static String deadLetterOf(String topic) {
        return topic + DLT_SUFFIX;
    }
}
