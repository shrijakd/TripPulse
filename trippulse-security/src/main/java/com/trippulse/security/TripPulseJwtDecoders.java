package com.trippulse.security;

import org.springframework.core.io.Resource;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Builds the decoders every TripPulse service uses. A token is accepted only if:
 * <ul>
 *   <li>it is signed with RS256 by a key the issuer publishes (no "none", no HMAC);</li>
 *   <li>{@code iss} is the configured issuer and {@code aud} contains the configured audience;</li>
 *   <li>it has a subject and an expiry, and is not expired (allowing a small clock skew).</li>
 * </ul>
 */
public final class TripPulseJwtDecoders {

    private TripPulseJwtDecoders() {
    }

    /** From the settings: the JWK set when configured, otherwise the PEM public key. */
    public static JwtDecoder from(JwtSettings settings) {
        if (settings.jwkSetUri() != null) {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(settings.jwkSetUri().toString())
                    .jwsAlgorithm(SignatureAlgorithm.RS256)
                    .build();
            decoder.setJwtValidator(validator(settings));
            return decoder;
        }
        if (settings.publicKeyLocation() != null) {
            return withPublicKey(readPublicKey(settings.publicKeyLocation()), settings);
        }
        throw new IllegalStateException("No way to check access tokens: set trippulse.security.jwt.jwk-set-uri "
                + "(the ops dashboard's /.well-known/jwks.json) or trippulse.security.jwt.public-key-location");
    }

    public static JwtDecoder withPublicKey(RSAPublicKey key, JwtSettings settings) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(key).signatureAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setJwtValidator(validator(settings));
        return decoder;
    }

    public static OAuth2TokenValidator<Jwt> validator(JwtSettings settings) {
        String audience = settings.audience();
        return new DelegatingOAuth2TokenValidator<>(List.of(
                new JwtTimestampValidator(settings.clockSkew()),
                new JwtIssuerValidator(settings.issuer()),
                new JwtClaimValidator<List<String>>(JwtClaimNames.AUD, aud -> aud != null && aud.contains(audience)),
                new JwtClaimValidator<String>(JwtClaimNames.SUB, sub -> sub != null && !sub.isBlank()),
                new JwtClaimValidator<Instant>(JwtClaimNames.EXP, Objects::nonNull)));
    }

    static RSAPublicKey readPublicKey(Resource location) {
        try (InputStream in = location.getInputStream()) {
            return RsaKeyConverters.x509().convert(in);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the JWT public key from " + location, e);
        }
    }
}
