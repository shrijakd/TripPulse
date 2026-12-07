package com.trippulse.ingestion.application.port.in;

import com.trippulse.domain.disruption.DisruptionSource;
import com.trippulse.ingestion.application.IngestionResult;
import com.trippulse.ingestion.domain.feed.FeedMessage;

/**
 * The single entry point for every disruption signal: webhooks, the poller and the simulator all
 * call this, so the demo exercises exactly the production path.
 */
public interface IngestFeedUseCase {

    /**
     * @throws com.trippulse.ingestion.application.PublishFailedException if the event could not be
     *         durably published. The caller should retry; the replay guard was released.
     */
    IngestionResult ingest(FeedMessage message, DisruptionSource source);
}
