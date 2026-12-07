package com.trippulse.orchestrator;

import com.trippulse.domain.booking.ItemType;
import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.impact.ImpactKind;
import com.trippulse.domain.impact.SeverityBand;
import com.trippulse.domain.shared.TimeWindow;
import com.trippulse.orchestrator.domain.CustomerInfo;
import com.trippulse.orchestrator.domain.ImpactedItem;
import com.trippulse.orchestrator.domain.ItemSnapshot;
import com.trippulse.orchestrator.domain.RebookingRequest;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * A Rome trip hit by a delayed inbound flight: the traveller lands late, so the coach, tour and
 * hotel check-in after landing are knock-on impacts available again from {@link #AVAILABLE}.
 */
public final class Fixtures {

    public static final Instant T0 = Instant.parse("2026-12-07T10:00:00Z");
    public static final Instant AVAILABLE = T0.plus(Duration.ofHours(7));

    public static final ItemSnapshot FLIGHT = new ItemSnapshot("F1", ItemType.FLIGHT, "BA", "BA0548 LHR-FCO", "LHR",
            new TimeWindow(T0, T0.plus(Duration.ofMinutes(150))), "BA-PNR-1");
    public static final ItemSnapshot COACH = new ItemSnapshot("C1", ItemType.COACH, "COACH-FCO", "Fiumicino airport transfer",
            "FCO", new TimeWindow(T0.plus(Duration.ofHours(3)), T0.plus(Duration.ofHours(4))), "COACH-REF-1");
    public static final ItemSnapshot TOUR = new ItemSnapshot("T1", ItemType.TOUR, "TOUR-FCO-VATICAN",
            "Vatican Museums Early Access", "FCO", new TimeWindow(T0.plus(Duration.ofHours(5)), T0.plus(Duration.ofHours(8))),
            "TOUR-REF-1");
    public static final ItemSnapshot HOTEL = new ItemSnapshot("H1", ItemType.HOTEL, "HTL-FCO-TREVI", "Trevi Palace", "FCO",
            new TimeWindow(T0.plus(Duration.ofHours(4)), T0.plus(Duration.ofDays(3))), "HTL-REF-1");
    public static final ItemSnapshot GUIDE = new ItemSnapshot("G1", ItemType.GUIDE, "GUIDE-FCO", "Rome walking guide", "FCO",
            new TimeWindow(T0.plus(Duration.ofHours(6)), T0.plus(Duration.ofHours(9))), "GUIDE-REF-1");

    private Fixtures() {
    }

    public static ImpactedItem flightDelayed() {
        return new ImpactedItem(FLIGHT, ImpactKind.DIRECT, "FLIGHT_DELAY +300 min", null);
    }

    public static ImpactedItem knockOn(ItemSnapshot item) {
        return knockOn(item, AVAILABLE);
    }

    public static ImpactedItem knockOn(ItemSnapshot item, Instant availableFrom) {
        return new ImpactedItem(item, ImpactKind.KNOCK_ON, "starts before arrival + connection", availableFrom);
    }

    public static RebookingRequest request(String impactId, ImpactedItem... items) {
        return request(impactId, "BK-1", items);
    }

    public static RebookingRequest request(String impactId, String bookingId, ImpactedItem... items) {
        return new RebookingRequest(impactId, bookingId, 3, "dis-1", DisruptionType.FLIGHT_DELAY, "FLT:BA0548:2026-12-07",
                new TimeWindow(T0, T0.plus(Duration.ofHours(5))), SeverityBand.HIGH, 72,
                new CustomerInfo("C-1", "Ada Lovelace", "en"), List.of(items), T0.minusSeconds(2), T0.minusSeconds(1),
                "episode-1", T0.minusSeconds(2));
    }
}
