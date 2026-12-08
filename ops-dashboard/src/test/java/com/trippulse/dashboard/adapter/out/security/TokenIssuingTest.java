package com.trippulse.dashboard.adapter.out.security;

import com.trippulse.dashboard.application.port.out.AccessTokenIssuer.IssuedToken;
import com.trippulse.dashboard.domain.Operator;
import com.trippulse.security.JwtSettings;
import com.trippulse.security.TripPulseClaims;
import com.trippulse.security.TripPulseJwtDecoders;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidationException;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TokenIssuingTest {

    static final SigningKey KEY = SigningKey.generate();
    final JwtSettings settings = JwtSettings.defaults();

    @Test
    void anIssuedTokenPassesTheSameChecksEveryServiceApplies() {
        JwtAccessTokenIssuer issuer = new JwtAccessTokenIssuer(KEY, settings, Duration.ofMinutes(60));
        Instant now = Instant.now();
        IssuedToken token = issuer.issue(new Operator("admin", "Demo Admin", Set.of("ADMIN")), now);

        JwtDecoder decoder = TripPulseJwtDecoders.withPublicKey(KEY.publicKey(), settings);
        Jwt jwt = decoder.decode(token.value());

        assertThat(jwt.getSubject()).isEqualTo("admin");
        assertThat(jwt.getClaimAsString(TripPulseClaims.NAME)).isEqualTo("Demo Admin");
        assertThat(jwt.getClaimAsStringList(TripPulseClaims.ROLES)).containsExactly("ADMIN", "AGENT");
        assertThat(jwt.getClaimAsString("iss")).isEqualTo(settings.issuer());
        assertThat(jwt.getAudience()).containsExactly(settings.audience());
        assertThat(jwt.getId()).isNotBlank();
        assertThat(jwt.getHeaders()).containsEntry("kid", KEY.keyId()).containsEntry("alg", "RS256");
        assertThat(token.expiresAt()).isEqualTo(now.plus(Duration.ofMinutes(60)));
    }

    @Test
    void anExpiredTokenIsRefused() {
        JwtAccessTokenIssuer issuer = new JwtAccessTokenIssuer(KEY, settings, Duration.ofMinutes(1));
        IssuedToken token = issuer.issue(new Operator("agent", null, Set.of("AGENT")), Instant.now().minus(Duration.ofHours(1)));

        assertThatThrownBy(() -> TripPulseJwtDecoders.withPublicKey(KEY.publicKey(), settings).decode(token.value()))
                .isInstanceOf(JwtValidationException.class);
    }

    @Test
    void theTokenLifetimeIsBounded() {
        assertThatThrownBy(() -> new JwtAccessTokenIssuer(KEY, settings, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new JwtAccessTokenIssuer(KEY, settings, Duration.ofDays(1))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void thePublishedKeySetHasNoPrivatePart() {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> keys = (List<Map<String, Object>>) KEY.publicJwkSet().get("keys");

        assertThat(keys).singleElement().satisfies(k -> {
            assertThat(k).containsEntry("kty", "RSA").containsEntry("kid", KEY.keyId()).containsEntry("use", "sig");
            assertThat(k).containsKeys("n", "e").doesNotContainKeys("d", "p", "q", "dp", "dq", "qi");
        });
    }

    @Test
    void aPemKeyGivesTheSameKeyIdEveryTime() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        byte[] pkcs8 = generator.generateKeyPair().getPrivate().getEncoded();
        String pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(pkcs8)
                + "\n-----END PRIVATE KEY-----\n";

        SigningKey first = SigningKey.fromPem(new ByteArrayResource(pem.getBytes(StandardCharsets.US_ASCII)));
        SigningKey second = SigningKey.fromPem(new ByteArrayResource(pem.getBytes(StandardCharsets.US_ASCII)));

        assertThat(first.keyId()).isEqualTo(second.keyId());
        assertThat(first.publicKey()).isEqualTo(second.publicKey());
    }

    @Test
    void aSmallKeyIsRefused() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";

        assertThatThrownBy(() -> SigningKey.fromPem(new ByteArrayResource(pem.getBytes(StandardCharsets.US_ASCII))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("2048");
    }
}
