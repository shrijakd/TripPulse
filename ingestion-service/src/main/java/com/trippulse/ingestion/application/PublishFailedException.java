package com.trippulse.ingestion.application;

/** The broker did not acknowledge the event. Nothing was lost: the caller is expected to retry. */
public class PublishFailedException extends RuntimeException {

    public PublishFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
