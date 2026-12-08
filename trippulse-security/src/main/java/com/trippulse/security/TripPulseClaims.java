package com.trippulse.security;

/** Claim names in TripPulse access tokens, beyond the registered ones (iss, sub, aud, exp, iat, jti). */
public final class TripPulseClaims {

    /** JSON array of role names, e.g. ["AGENT"] or ["ADMIN","AGENT"]. */
    public static final String ROLES = "roles";

    /** Human-readable name shown in audit trails and the dashboard. */
    public static final String NAME = "name";

    private TripPulseClaims() {
    }
}
