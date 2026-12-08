package com.trippulse.dashboard.application.port.out;

import com.trippulse.dashboard.domain.Operator;

import java.time.Instant;

/** Signs access tokens that every TripPulse API accepts. */
public interface AccessTokenIssuer {

    IssuedToken issue(Operator operator, Instant now);

    record IssuedToken(String value, Instant expiresAt) {
    }
}
