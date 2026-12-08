package com.trippulse.dashboard.adapter.out.security;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.trippulse.dashboard.application.port.out.AccessTokenIssuer;
import com.trippulse.dashboard.domain.Operator;
import com.trippulse.security.JwtSettings;
import com.trippulse.security.TripPulseClaims;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * RS256 access tokens: {@code iss}, {@code aud}, {@code sub} (username), {@code name},
 * {@code roles}, {@code iat}, {@code exp} and a unique {@code jti}. No refresh token: when it
 * expires, the person signs in again.
 */
public final class JwtAccessTokenIssuer implements AccessTokenIssuer {

    private final NimbusJwtEncoder encoder;
    private final SigningKey key;
    private final JwtSettings settings;
    private final Duration ttl;

    public JwtAccessTokenIssuer(SigningKey key, JwtSettings settings, Duration ttl) {
        if (ttl.isNegative() || ttl.isZero() || ttl.compareTo(Duration.ofHours(12)) > 0) {
            throw new IllegalArgumentException("token ttl must be between 1 second and 12 hours");
        }
        this.encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key.jwk())));
        this.key = key;
        this.settings = settings;
        this.ttl = ttl;
    }

    @Override
    public IssuedToken issue(Operator operator, Instant now) {
        Instant expires = now.plus(ttl);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(settings.issuer())
                .audience(List.of(settings.audience()))
                .subject(operator.username())
                .claim(TripPulseClaims.NAME, operator.displayName())
                .claim(TripPulseClaims.ROLES, operator.roles().stream().sorted().toList())
                .issuedAt(now)
                .notBefore(now)
                .expiresAt(expires)
                .id(UUID.randomUUID().toString())
                .build();
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(key.keyId()).type("JWT").build();
        return new IssuedToken(encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue(), expires);
    }
}
