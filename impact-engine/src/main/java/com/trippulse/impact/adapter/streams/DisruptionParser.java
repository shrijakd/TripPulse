package com.trippulse.impact.adapter.streams;

import com.trippulse.avro.disruption.DisruptionEvent;
import com.trippulse.contracts.Topics;
import com.trippulse.contracts.TripPulseHeaders;
import com.trippulse.impact.adapter.avro.AvroMapping;
import com.trippulse.impact.application.port.out.ImpactMetrics;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.streams.processor.api.FixedKeyProcessor;
import org.apache.kafka.streams.processor.api.FixedKeyProcessorContext;
import org.apache.kafka.streams.processor.api.FixedKeyRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;

/**
 * Validates each alert before it can touch state. Rejected alerts get a {@code tp-dlt-reason}
 * header and go to {@code disruptions.raw.DLT} inside the same transaction as everything else.
 *
 * <p>Besides domain validity, it checks that the record key equals the alert's impact key. The
 * key decides the partition; an alert keyed by anything else sits on a partition whose task does
 * not hold that impact key's bookings, and would silently match nothing.
 */
final class DisruptionParser implements FixedKeyProcessor<String, DisruptionEvent, ParsedDisruption> {

    private static final Logger log = LoggerFactory.getLogger(DisruptionParser.class);

    private final ImpactMetrics metrics;
    private FixedKeyProcessorContext<String, ParsedDisruption> context;

    DisruptionParser(ImpactMetrics metrics) {
        this.metrics = metrics;
    }

    @Override
    public void init(FixedKeyProcessorContext<String, ParsedDisruption> context) {
        this.context = context;
    }

    @Override
    public void process(FixedKeyRecord<String, DisruptionEvent> record) {
        DisruptionEvent event = record.value();
        if (event == null) {
            return;                                   // tombstones carry nothing to assess
        }
        ParsedDisruption parsed;
        if (!event.getScope().getKey().equals(record.key())) {
            parsed = ParsedDisruption.invalid(event,
                    "record key " + record.key() + " does not match scope " + event.getScope().getKey());
        } else {
            try {
                parsed = ParsedDisruption.valid(event, AvroMapping.toDomain(event));
            } catch (IllegalArgumentException e) {
                parsed = ParsedDisruption.invalid(event, e.getMessage());
            }
        }
        if (parsed.isValid()) {
            context.forward(record.withValue(parsed));
            return;
        }
        log.warn("Dead-lettering alert {}: {}", event.getEventId(), parsed.error());
        metrics.rejected(Topics.DISRUPTIONS_RAW, "invalid");
        // Keep the original headers (trace context, idempotency key) and add the reason.
        RecordHeaders headers = new RecordHeaders(record.headers().toArray());
        headers.add(TripPulseHeaders.DLT_REASON, parsed.error().getBytes(StandardCharsets.UTF_8));
        context.forward(record.withValue(parsed).withHeaders(headers));
    }
}
