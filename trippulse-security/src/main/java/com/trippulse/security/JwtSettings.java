package com.trippulse.security;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.core.io.Resource;

import java.net.URI;
import java.time.Duration;

/**
 * How a service checks access tokens.
 *
 * @param jwkSetUri         where the issuer publishes its public keys (the ops dashboard's
 *                          {@code /.well-known/jwks.json}). Keys are cached and re-fetched when a
 *                          token carries an unknown key id, so the issuer can rotate keys.
 * @param publicKeyLocation alternative to the JWK set: a PEM public key (tests, air-gapped setups)
 * @param issuer            the only accepted {@code iss}
 * @param audience          must be one of the token's {@code aud} values
 * @param clockSkew         tolerance for {@code exp}/{@code nbf} between machines
 */
@ConfigurationProperties("trippulse.security.jwt")
public record JwtSettings(URI jwkSetUri,
                          Resource publicKeyLocation,
                          @DefaultValue(DEFAULT_ISSUER) String issuer,
                          @DefaultValue(DEFAULT_AUDIENCE) String audience,
                          @DefaultValue("30s") Duration clockSkew) {

    public static final String DEFAULT_ISSUER = "trippulse-ops-dashboard";
    public static final String DEFAULT_AUDIENCE = "trippulse-api";

    public JwtSettings {
        if (issuer == null || issuer.isBlank()) {
            throw new IllegalArgumentException("trippulse.security.jwt.issuer must not be blank");
        }
        if (audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("trippulse.security.jwt.audience must not be blank");
        }
        if (clockSkew == null || clockSkew.isNegative()) {
            throw new IllegalArgumentException("trippulse.security.jwt.clock-skew must be zero or positive");
        }
    }

    public static JwtSettings defaults() {
        return new JwtSettings(null, null, DEFAULT_ISSUER, DEFAULT_AUDIENCE, Duration.ofSeconds(30));
    }
}
