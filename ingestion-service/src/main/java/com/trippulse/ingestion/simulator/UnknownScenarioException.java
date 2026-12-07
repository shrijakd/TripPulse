package com.trippulse.ingestion.simulator;

public class UnknownScenarioException extends RuntimeException {

    public UnknownScenarioException(String name) {
        super("unknown scenario '" + name + "'");
    }
}
