package com.trippulse.ingestion.adapter.in.poll;

import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.ingestion.application.PublishFailedException;
import com.trippulse.ingestion.application.port.in.IngestFeedUseCase;
import com.trippulse.ingestion.domain.feed.FlightStatusUpdate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;

/**
 * Pull adapter for feeds that cannot push. Polls {@code GET <url>?since=<cursor>} and feeds each
 * update through the same use case as the webhook.
 *
 * <p>Cursor handling is at-least-once. The cursor only advances once every update in the page is
 * handled. If publishing fails, the page is fetched again on the next poll; updates already
 * published come back as DUPLICATE and are dropped. The cursor is kept in memory: after a
 * restart, the feed's own retention window is re-read and the replay guard absorbs the repeats.
 */
public class FlightStatusPoller {

    private static final Logger log = LoggerFactory.getLogger(FlightStatusPoller.class);

    /** The page format the mock feed serves. */
    public record FeedPage(String cursor, List<FlightStatusUpdate> updates) {
        public FeedPage {
            updates = updates == null ? List.of() : updates;
        }
    }

    private final RestClient client;
    private final IngestFeedUseCase ingest;
    private volatile String cursor;

    public FlightStatusPoller(RestClient client, IngestFeedUseCase ingest) {
        this.client = client;
        this.ingest = ingest;
    }

    @Scheduled(fixedDelayString = "${trippulse.ingestion.poller.flight-status.interval:PT30S}",
            initialDelayString = "${trippulse.ingestion.poller.flight-status.initial-delay:PT10S}")
    public void poll() {
        FeedPage page;
        try {
            page = client.get()
                    .uri(b -> cursor == null ? b.build() : b.queryParam("since", cursor).build())
                    .retrieve()
                    .body(FeedPage.class);
        } catch (RestClientException e) {
            log.warn("Flight status feed unavailable: {}", e.getMessage());
            return;
        }
        if (page == null) {
            return;
        }
        for (FlightStatusUpdate update : page.updates()) {
            try {
                ingest.ingest(update, DisruptionSource.FLIGHT_STATUS_FEED);
            } catch (PublishFailedException e) {
                log.warn("Publishing failed; will re-read from cursor {} on the next poll", cursor);
                return;
            }
        }
        if (page.cursor() != null) {
            cursor = page.cursor();
        }
    }

    String cursor() {
        return cursor;
    }
}
