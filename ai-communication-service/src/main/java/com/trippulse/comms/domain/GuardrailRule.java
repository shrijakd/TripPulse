package com.trippulse.comms.domain;

/** The checks a draft must pass before it is sent. */
public enum GuardrailRule {
    /** A number that is not on the fact sheet: an invented price, duration, count or date. */
    NUMBER_NOT_IN_FACTS,
    /** A clock time that matches no time on the fact sheet. */
    TIME_NOT_IN_FACTS,
    /** A reference code that is not on the fact sheet. */
    REFERENCE_NOT_IN_FACTS,
    /** A currency, a price, or a promise of a refund, voucher or compensation. The facts have no money. */
    MONEY_OR_COMPENSATION,
    /** A link, an email address or a phone number: a phishing pattern, and never in the facts. */
    CONTACT_DETAILS,
    /** Says the trip was rebooked or changed when the outcome is not REBOOKED. */
    CONTRADICTS_OUTCOME,
    /** Leaves out a new hotel, tour, guide or coach the customer must be told about. */
    MISSING_NEW_ARRANGEMENT,
    /** Does not address the customer by name. */
    MISSING_CUSTOMER_NAME,
    /** Empty or too long for its channel. */
    LENGTH
}
