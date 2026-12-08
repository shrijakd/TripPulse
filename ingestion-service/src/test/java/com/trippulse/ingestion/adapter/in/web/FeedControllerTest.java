package com.trippulse.ingestion.adapter.in.web;

import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.ingestion.application.IngestionResult;
import com.trippulse.ingestion.application.PublishFailedException;
import com.trippulse.ingestion.application.port.in.IngestFeedUseCase;
import com.trippulse.ingestion.domain.feed.FlightStatusUpdate;
import com.trippulse.ingestion.domain.feed.SupplierStatusUpdate;
import com.trippulse.ingestion.domain.feed.WeatherAlert;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Feeds are machine-to-machine webhooks: these requests carry no token, and the real security
 * configuration lets them through.
 */
@WebMvcTest(controllers = FeedController.class, properties = "trippulse.simulator.enabled=false")
@org.springframework.context.annotation.Import({com.trippulse.ingestion.config.SecurityConfig.class,
        com.trippulse.security.test.TestJwts.Decoder.class})
class FeedControllerTest {

    private static final String FLIGHT = """
            {"updateId":"u1","flightNumber":"BA117","origin":"LHR","destination":"FCO",
             "scheduledDeparture":"2026-12-07T10:00:00Z","estimatedDeparture":"2026-12-07T13:00:00Z",
             "status":"DELAYED","reportedAt":"2026-12-07T06:00:00Z"}""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    IngestFeedUseCase ingest;

    @Test
    void publishedIs202WithTheEventId() throws Exception {
        when(ingest.ingest(any(), any())).thenReturn(new IngestionResult(IngestionResult.Outcome.PUBLISHED, "e-1", null));

        mvc.perform(post("/api/v1/feeds/flight-status").contentType(MediaType.APPLICATION_JSON).content(FLIGHT))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.outcome").value("PUBLISHED"))
                .andExpect(jsonPath("$.eventId").value("e-1"));

        verify(ingest).ingest(isA(FlightStatusUpdate.class), eq(DisruptionSource.FLIGHT_STATUS_FEED));
    }

    @Test
    void duplicateIs200SoTheFeedStopsRetrying() throws Exception {
        when(ingest.ingest(any(), any())).thenReturn(new IngestionResult(IngestionResult.Outcome.DUPLICATE, "e-1", "already published"));

        mvc.perform(post("/api/v1/feeds/flight-status").contentType(MediaType.APPLICATION_JSON).content(FLIGHT))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("DUPLICATE"));
    }

    @Test
    void domainValidationErrorBecomesA400WithTheReason() throws Exception {
        String noEstimate = FLIGHT.replace("\"estimatedDeparture\":\"2026-12-07T13:00:00Z\",", "");

        mvc.perform(post("/api/v1/feeds/flight-status").contentType(MediaType.APPLICATION_JSON).content(noEstimate))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid feed message"))
                .andExpect(jsonPath("$.detail").value("a DELAYED update needs estimatedDeparture"));
        verifyNoInteractions(ingest);
    }

    @Test
    void unknownEnumValueIsA400() throws Exception {
        mvc.perform(post("/api/v1/feeds/flight-status").contentType(MediaType.APPLICATION_JSON)
                        .content(FLIGHT.replace("DELAYED", "LATE")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void brokerOutageIs503WithRetryAfter() throws Exception {
        when(ingest.ingest(any(), any())).thenThrow(new PublishFailedException("broker did not acknowledge", new RuntimeException()));

        mvc.perform(post("/api/v1/feeds/flight-status").contentType(MediaType.APPLICATION_JSON).content(FLIGHT))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "5"));
    }

    @Test
    void weatherAndSupplierFeedsAreTaggedWithTheirSource() throws Exception {
        when(ingest.ingest(any(), any())).thenReturn(new IngestionResult(IngestionResult.Outcome.IGNORED, "e", "minor"));

        mvc.perform(post("/api/v1/feeds/weather-alerts").contentType(MediaType.APPLICATION_JSON).content("""
                        {"alertId":"w1","location":"FCO","phenomenon":"STORM","severity":"SEVERE",
                         "effective":"2026-12-07T09:00:00Z","expires":"2026-12-07T15:00:00Z",
                         "closesAirport":true,"issuedAt":"2026-12-07T06:00:00Z"}"""))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/feeds/supplier-status").contentType(MediaType.APPLICATION_JSON).content("""
                        {"updateId":"s1","supplierId":"COACH-BCN","supplierType":"COACH","status":"CLOSED",
                         "reportedAt":"2026-12-07T06:00:00Z"}"""))
                .andExpect(status().isOk());

        verify(ingest).ingest(isA(WeatherAlert.class), eq(DisruptionSource.WEATHER_FEED));
        verify(ingest).ingest(isA(SupplierStatusUpdate.class), eq(DisruptionSource.SUPPLIER_FEED));
    }
}
