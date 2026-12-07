package com.trippulse.ingestion.adapter.in.poll;

import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.ingestion.application.IngestionResult;
import com.trippulse.ingestion.application.PublishFailedException;
import com.trippulse.ingestion.domain.feed.FeedMessage;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class FlightStatusPollerTest {

    private static final String PAGE = """
            {"cursor":"%s","updates":[
              {"updateId":"u1","flightNumber":"BA117","origin":"LHR","destination":"FCO",
               "scheduledDeparture":"2026-12-07T10:00:00Z","estimatedDeparture":"2026-12-07T12:00:00Z",
               "status":"DELAYED","reportedAt":"2026-12-07T06:00:00Z"},
              {"updateId":"u2","flightNumber":"AZ204","origin":"FCO","destination":"LHR",
               "scheduledDeparture":"2026-12-07T11:00:00Z","status":"CANCELLED","reportedAt":"2026-12-07T06:00:00Z"}]}""";

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://feed.test/flight-status");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final List<FeedMessage> ingested = new ArrayList<>();
    private final List<DisruptionSource> sources = new ArrayList<>();
    private int failOnCall = -1;

    private FlightStatusPoller poller() {
        return new FlightStatusPoller(builder.build(), (m, s) -> {
            if (ingested.size() == failOnCall) {
                failOnCall = -1;
                throw new PublishFailedException("down", new RuntimeException());
            }
            ingested.add(m);
            sources.add(s);
            return new IngestionResult(IngestionResult.Outcome.PUBLISHED, "e", null);
        });
    }

    @Test
    void ingestsEveryUpdateAndAdvancesTheCursor() {
        FlightStatusPoller poller = poller();
        server.expect(requestTo("http://feed.test/flight-status"))
                .andRespond(withSuccess(PAGE.formatted("c-1"), MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://feed.test/flight-status?since=c-1"))
                .andRespond(withSuccess("{\"cursor\":\"c-1\",\"updates\":[]}", MediaType.APPLICATION_JSON));

        poller.poll();
        poller.poll();

        server.verify();
        assertThat(ingested).extracting(FeedMessage::sourceEventId).containsExactly("u1", "u2");
        assertThat(sources).containsOnly(DisruptionSource.FLIGHT_STATUS_FEED);
        assertThat(poller.cursor()).isEqualTo("c-1");
    }

    @Test
    void cursorStaysPutWhenPublishingFailsSoThePageIsReRead() {
        FlightStatusPoller poller = poller();
        failOnCall = 1;
        server.expect(requestTo("http://feed.test/flight-status"))
                .andRespond(withSuccess(PAGE.formatted("c-1"), MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://feed.test/flight-status"))
                .andRespond(withSuccess(PAGE.formatted("c-1"), MediaType.APPLICATION_JSON));

        poller.poll();
        assertThat(poller.cursor()).isNull();
        poller.poll();

        server.verify();
        assertThat(poller.cursor()).isEqualTo("c-1");
        // u1 is handled twice; in production the second time is a DUPLICATE, dropped by the replay guard.
        assertThat(ingested).extracting(FeedMessage::sourceEventId).containsExactly("u1", "u1", "u2");
    }

    @Test
    void feedOutageIsLoggedNotThrown() {
        FlightStatusPoller poller = poller();
        server.expect(requestTo("http://feed.test/flight-status")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        poller.poll();

        assertThat(ingested).isEmpty();
        assertThat(poller.cursor()).isNull();
    }
}
