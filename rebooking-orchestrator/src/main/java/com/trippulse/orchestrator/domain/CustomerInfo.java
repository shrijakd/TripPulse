package com.trippulse.orchestrator.domain;

/** The traveller the outcome is for. Only the reference data the flow needs, no contact details. */
public record CustomerInfo(String customerId, String displayName, String preferredLanguage) {

    public static final CustomerInfo UNKNOWN = new CustomerInfo("unknown", "Traveller", "en");

    public CustomerInfo {
        customerId = blankTo(customerId, "unknown");
        displayName = blankTo(displayName, "Traveller");
        preferredLanguage = blankTo(preferredLanguage, "en");
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
