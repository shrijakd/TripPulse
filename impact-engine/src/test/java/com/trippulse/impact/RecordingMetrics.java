package com.trippulse.impact;

import com.trippulse.domain.disruption.DisruptionType;
import com.trippulse.domain.impact.SeverityBand;
import com.trippulse.impact.application.port.out.ImpactMetrics;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Records metric calls as strings, e.g. {@code "alert FLIGHT_DELAY merged"}. */
public final class RecordingMetrics implements ImpactMetrics {

    public final List<String> events = new CopyOnWriteArrayList<>();

    @Override
    public void alert(DisruptionType type, String decision) {
        events.add("alert " + type + " " + decision);
    }

    @Override
    public void impact(SeverityBand band) {
        events.add("impact " + band);
    }

    @Override
    public void assessmentLatency(Duration latency) {
        events.add("latency");
    }

    @Override
    public void booking(String outcome) {
        events.add("booking " + outcome);
    }

    @Override
    public void rejected(String topic, String reason) {
        events.add("rejected " + topic + " " + reason);
    }

    public long count(String prefix) {
        return events.stream().filter(e -> e.startsWith(prefix)).count();
    }
}
