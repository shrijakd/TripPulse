package com.trippulse.domain.booking;

import com.trippulse.domain.shared.CustomerId;
import com.trippulse.domain.shared.Preconditions;

/**
 * The minimum customer data the disruption flow needs. Contact details (email, phone) deliberately
 * live in the CRM, not in events, so PII does not spread across Kafka topics and logs.
 *
 * @param preferredLanguage BCP-47 tag, e.g. "en" or "es-MX"; drives message language
 */
public record Customer(CustomerId id, String displayName, String preferredLanguage) {

    public Customer {
        Preconditions.requireNonNull(id, "id");
        Preconditions.requireNonBlank(displayName, "displayName");
        preferredLanguage = preferredLanguage == null || preferredLanguage.isBlank() ? "en" : preferredLanguage;
    }
}
