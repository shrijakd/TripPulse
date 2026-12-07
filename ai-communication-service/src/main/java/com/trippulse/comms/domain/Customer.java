package com.trippulse.comms.domain;

import java.util.Locale;
import java.util.Objects;

/** The customer as the outcome describes them. Contact details stay in the CRM. */
public record Customer(String customerId, String displayName, String language) {

    public Customer {
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(displayName, "displayName");
        language = language == null || language.isBlank() ? "en" : language.strip();
    }

    /** The first word of the display name: what a message greets the customer with. */
    public String firstName() {
        String trimmed = displayName.strip();
        int space = trimmed.indexOf(' ');
        return space < 0 ? trimmed : trimmed.substring(0, space);
    }

    /** The primary language subtag, lower case: "pt-BR" becomes "pt". */
    public String primaryLanguage() {
        String tag = language.replace('_', '-');
        int dash = tag.indexOf('-');
        return (dash < 0 ? tag : tag.substring(0, dash)).toLowerCase(Locale.ROOT);
    }
}
