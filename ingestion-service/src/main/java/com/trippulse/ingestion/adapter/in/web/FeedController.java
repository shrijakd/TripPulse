package com.trippulse.ingestion.adapter.in.web;

import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.ingestion.application.IngestionResult;
import com.trippulse.ingestion.application.port.in.IngestFeedUseCase;
import com.trippulse.ingestion.domain.feed.FeedMessage;
import com.trippulse.ingestion.domain.feed.FlightStatusUpdate;
import com.trippulse.ingestion.domain.feed.SupplierStatusUpdate;
import com.trippulse.ingestion.domain.feed.WeatherAlert;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Push endpoints (webhooks) for upstream feeds.
 *
 * <p>Status codes tell the feed what to do next: 202 = published; 200 = nothing new (duplicate or
 * not actionable), do not retry; 400 = malformed, do not retry; 503 = retry later.
 */
@RestController
@RequestMapping("/api/v1/feeds")
class FeedController {

    private final IngestFeedUseCase ingest;

    FeedController(IngestFeedUseCase ingest) {
        this.ingest = ingest;
    }

    @PostMapping("/flight-status")
    ResponseEntity<IngestionResult> flightStatus(@RequestBody FlightStatusUpdate update) {
        return respond(update, DisruptionSource.FLIGHT_STATUS_FEED);
    }

    @PostMapping("/weather-alerts")
    ResponseEntity<IngestionResult> weatherAlert(@RequestBody WeatherAlert alert) {
        return respond(alert, DisruptionSource.WEATHER_FEED);
    }

    @PostMapping("/supplier-status")
    ResponseEntity<IngestionResult> supplierStatus(@RequestBody SupplierStatusUpdate update) {
        return respond(update, DisruptionSource.SUPPLIER_FEED);
    }

    private ResponseEntity<IngestionResult> respond(FeedMessage message, DisruptionSource source) {
        IngestionResult result = ingest.ingest(message, source);
        HttpStatus status = result.outcome() == IngestionResult.Outcome.PUBLISHED ? HttpStatus.ACCEPTED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result);
    }
}
