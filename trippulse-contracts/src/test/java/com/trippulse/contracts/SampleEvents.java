package com.trippulse.contracts;

import com.trippulse.avro.booking.BookingItinerary;
import com.trippulse.avro.booking.BookingStatus;
import com.trippulse.avro.booking.ItineraryItem;
import com.trippulse.avro.comms.AgentSummary;
import com.trippulse.avro.comms.Channel;
import com.trippulse.avro.comms.CommunicationGenerated;
import com.trippulse.avro.comms.CustomerMessage;
import com.trippulse.avro.comms.GenerationMode;
import com.trippulse.avro.common.AlertLevel;
import com.trippulse.avro.common.CustomerRef;
import com.trippulse.avro.common.DisruptionType;
import com.trippulse.avro.common.ItemType;
import com.trippulse.avro.common.RebookingOutcomeStatus;
import com.trippulse.avro.common.SagaStatus;
import com.trippulse.avro.common.SagaStep;
import com.trippulse.avro.common.SeverityBand;
import com.trippulse.avro.common.TimeWindow;
import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.avro.disruption.DisruptionSource;
import com.trippulse.avro.disruption.FlightStatusDetails;
import com.trippulse.avro.disruption.ImpactScope;
import com.trippulse.avro.disruption.ScopeType;
import com.trippulse.avro.disruption.WeatherDetails;
import com.trippulse.avro.disruption.WeatherPhenomenon;
import com.trippulse.avro.impact.AffectedItem;
import com.trippulse.avro.impact.ImpactKind;
import com.trippulse.avro.impact.ImpactedBooking;
import com.trippulse.avro.saga.ChangeAction;
import com.trippulse.avro.saga.ItemChange;
import com.trippulse.avro.saga.RebookingOutcome;
import com.trippulse.avro.saga.SagaProgressEvent;
import com.trippulse.avro.saga.StepStatus;
import org.apache.avro.specific.SpecificRecord;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Fully populated sample of every top-level contract. Published in the test-jar so all services'
 * tests share one realistic event set (the Rome trip: BA117 LHR-FCO on 7 Dec 2026).
 */
public final class SampleEvents {

    /** Millisecond precision on purpose: timestamp-millis drops anything finer. */
    public static final Instant T0 = Instant.parse("2026-12-07T10:00:00Z");

    private SampleEvents() {
    }

    public static TimeWindow window(Instant start, Duration length) {
        return TimeWindow.newBuilder().setStart(start).setEnd(start.plus(length)).build();
    }

    public static CustomerRef customer() {
        return CustomerRef.newBuilder().setCustomerId("CU-1").setDisplayName("Ada Lovelace").build();
    }

    public static DisruptionEvent flightDelay() {
        return DisruptionEvent.newBuilder()
                .setEventId("8a1f4f8e-2b0c-4b8f-9a53-6d3f0b6f2c11")
                .setSourceEventId("flightfeed-778812")
                .setSource(DisruptionSource.FLIGHT_STATUS_FEED)
                .setType(DisruptionType.FLIGHT_DELAY)
                .setScope(ImpactScope.newBuilder().setScopeType(ScopeType.FLIGHT).setKey("FLT:BA0117:2026-12-07").build())
                .setAlertLevel(AlertLevel.HIGH)
                .setWindow(window(T0, Duration.ofMinutes(180)))
                .setDetails(FlightStatusDetails.newBuilder()
                        .setFlightNumber("BA0117").setOrigin("LHR").setDestination("FCO")
                        .setScheduledDeparture(T0).setEstimatedDeparture(T0.plus(Duration.ofMinutes(180)))
                        .setDelayMinutes(180).build())
                .setDelayMinutes(180)
                .setDescription("BA117 delayed 3h, late inbound aircraft")
                .setOccurredAt(T0.minusSeconds(300))
                .setIngestedAt(T0.minusSeconds(299))
                .build();
    }

    public static DisruptionEvent storm() {
        return DisruptionEvent.newBuilder()
                .setEventId("c0b7d1d2-3f39-4e5e-8a7b-0e1d1f2a3b4c")
                .setSourceEventId("wx-FCO-20261207-01")
                .setSource(DisruptionSource.SIMULATOR)
                .setType(DisruptionType.AIRPORT_CLOSURE)
                .setScope(ImpactScope.newBuilder().setScopeType(ScopeType.LOCATION).setKey("LOC:FCO").build())
                .setAlertLevel(AlertLevel.CRITICAL)
                .setWindow(window(T0, Duration.ofHours(6)))
                .setDetails(WeatherDetails.newBuilder()
                        .setPhenomenon(WeatherPhenomenon.STORM).setHeadline("Storm closes FCO for 6h")
                        .setWindSpeedKph(110).build())
                .setOccurredAt(T0)
                .setIngestedAt(T0.plusMillis(40))
                .build();
    }

    public static BookingItinerary romeTrip() {
        return BookingItinerary.newBuilder()
                .setBookingId("BK-1")
                .setVersion(3)
                .setStatus(BookingStatus.CONFIRMED)
                .setCustomer(customer())
                .setItems(List.of(
                        ItineraryItem.newBuilder()
                                .setItemId("F1").setItemType(ItemType.FLIGHT).setSupplierId("BA")
                                .setName("BA0117 LHR-FCO").setLocationCode("LHR").setDestinationCode("FCO")
                                .setFlightNumber("BA0117").setWindow(window(T0, Duration.ofMinutes(150)))
                                .setSupplierReference("BA-PNR-1").build(),
                        ItineraryItem.newBuilder()
                                .setItemId("T1").setItemType(ItemType.TOUR).setSupplierId("TOUR-ROMA-1")
                                .setName("Colosseum Underground").setLocationCode("FCO")
                                .setWindow(window(T0.plus(Duration.ofHours(6)), Duration.ofHours(2)))
                                .build()))
                .setUpdatedAt(T0.minus(Duration.ofDays(30)))
                .build();
    }

    public static ImpactedBooking impactedRomeTrip() {
        return ImpactedBooking.newBuilder()
                .setImpactId("imp-5d1c0c9a")
                .setBookingId("BK-1")
                .setBookingVersion(3)
                .setDisruptionId(flightDelay().getEventId())
                .setDisruptionType(DisruptionType.FLIGHT_DELAY)
                .setImpactKey("FLT:BA0117:2026-12-07")
                .setAlertLevel(AlertLevel.HIGH)
                .setDisruptionWindow(window(T0, Duration.ofMinutes(180)))
                .setAffectedItems(List.of(
                        AffectedItem.newBuilder().setItemId("F1").setItemType(ItemType.FLIGHT)
                                .setWindow(window(T0, Duration.ofMinutes(150))).setImpactKind(ImpactKind.DIRECT)
                                .setReason("FLIGHT_DELAY on FLT:BA0117:2026-12-07 (+180 min)").build(),
                        AffectedItem.newBuilder().setItemId("T1").setItemType(ItemType.TOUR)
                                .setWindow(window(T0.plus(Duration.ofHours(6)), Duration.ofHours(2)))
                                .setImpactKind(ImpactKind.KNOCK_ON)
                                .setReason("starts before BA0117 arrival + 90 min connection").build()))
                .setSeverityScore(88)
                .setSeverityBand(SeverityBand.CRITICAL)
                .setScoreFactors(List.of("base FLIGHT_DELAY(180m) +40", "alert HIGH +10"))
                .setMergedAlertCount(3)
                .setDisruptionIngestedAt(T0.minusSeconds(299))
                .setAssessedAt(T0.minusSeconds(298))
                .build();
    }

    public static SagaProgressEvent holdTourFailed() {
        return SagaProgressEvent.newBuilder()
                .setEventId("evt-77")
                .setSagaId("saga-1")
                .setBookingId("BK-1")
                .setImpactId("imp-5d1c0c9a")
                .setStep(SagaStep.HOLD_TOUR)
                .setStepStatus(StepStatus.FAILED)
                .setSagaStatus(SagaStatus.COMPENSATING)
                .setAttempt(3)
                .setDetail("tour supplier returned 503 after 3 attempts")
                .setSequence(4)
                .setOccurredAt(T0)
                .build();
    }

    public static RebookingOutcome rebooked() {
        return RebookingOutcome.newBuilder()
                .setOutcomeId("out-1")
                .setSagaId("saga-1")
                .setBookingId("BK-1")
                .setImpactId("imp-5d1c0c9a")
                .setDisruptionId(flightDelay().getEventId())
                .setDisruptionType(DisruptionType.FLIGHT_DELAY)
                .setDisruptionScopeKey("FLT:BA0117:2026-12-07")
                .setDisruptionWindow(window(T0, Duration.ofMinutes(180)))
                .setSeverityBand(SeverityBand.CRITICAL)
                .setStatus(RebookingOutcomeStatus.REBOOKED)
                .setCustomer(customer())
                .setChanges(List.of(ItemChange.newBuilder()
                        .setItemId("T1").setItemType(ItemType.TOUR).setAction(ChangeAction.RESCHEDULED)
                        .setOriginalSupplierId("TOUR-ROMA-1").setOriginalName("Colosseum Underground")
                        .setOriginalWindow(window(T0.plus(Duration.ofHours(6)), Duration.ofHours(2)))
                        .setNewSupplierId("TOUR-ROMA-1").setNewName("Colosseum Underground")
                        .setNewWindow(window(T0.plus(Duration.ofHours(24)), Duration.ofHours(2)))
                        .setNewSupplierReference("TR-2")
                        .build()))
                .setDisruptionIngestedAt(T0.minusSeconds(299))
                .setDecidedAt(T0.minusSeconds(298))
                .build();
    }

    public static CommunicationGenerated message() {
        return CommunicationGenerated.newBuilder()
                .setMessageId("msg-out-1")
                .setOutcomeId("out-1")
                .setSagaId("saga-1")
                .setBookingId("BK-1")
                .setOutcomeStatus(RebookingOutcomeStatus.REBOOKED)
                .setCustomerMessage(CustomerMessage.newBuilder()
                        .setChannel(Channel.EMAIL).setLanguage("en")
                        .setSubject("Your Colosseum tour has moved")
                        .setBody("Hi Ada, your flight BA0117 is delayed ...").build())
                .setAgentSummary(AgentSummary.newBuilder()
                        .setHeadline("BK-1 rebooked after BA0117 delay")
                        .setSummary("Tour T1 rescheduled to 8 Dec.")
                        .setRecommendedActions(List.of("none"))
                        .build())
                .setGenerationMode(GenerationMode.LLM)
                .setModel("claude-sonnet-5-5")
                .setGeneratedAt(T0)
                .build();
    }

    /** One instance of every top-level record published to a topic. */
    public static List<SpecificRecord> allTopLevel() {
        return List.of(flightDelay(), storm(), romeTrip(), impactedRomeTrip(), holdTourFailed(), rebooked(), message());
    }
}
