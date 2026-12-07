package com.trippulse.ingestion.application.port.out;

import com.trippulse.ingestion.application.PublishFailedException;
import com.trippulse.ingestion.domain.normalize.NormalizedDisruption;

import java.time.Instant;

public interface DisruptionPublisher {

    /** Blocks until the broker has acknowledged the event (acks=all), or throws. */
    void publish(NormalizedDisruption disruption, Instant ingestedAt) throws PublishFailedException;
}
