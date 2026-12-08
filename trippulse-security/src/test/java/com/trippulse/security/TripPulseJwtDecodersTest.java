package com.trippulse.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.trippulse.security.test.TestJwts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.FileSystemResource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TripPulseJwtDecodersTest {

    private final JwtDecoder decoder = TestJwts.decoder();

    @Test
    void acceptsAValidToken() {
        Jwt jwt = decoder.decode(TestJwts.token("agent-7", List.of("AGENT")));

        assertThat(jwt.getSubject()).isEqualTo("agent-7");
        assertThat(jwt.getClaimAsStringList(TripPulseClaims.ROLES)).containsExactly("AGENT");
    }

    @Test
    void rejectsAnExpiredToken() {
        Instant past = Instant.now().minus(Duration.ofHours(1));
        String token = TestJwts.token(c -> c.issuedAt(past.minusSeconds(60)).expiresAt(past));

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class).hasMessageContaining("expired");
    }

    @Test
    void toleratesSmallClockSkew() {
        Instant justNow = Instant.now().minusSeconds(5);
        String token = TestJwts.token(c -> c.issuedAt(justNow.minusSeconds(60)).expiresAt(justNow));

        assertThat(decoder.decode(token).getSubject()).isEqualTo(TestJwts.AGENT_USER);
    }

    @Test
    void rejectsAnotherIssuer() {
        String token = TestJwts.token(c -> c.issuer("someone-else"));

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class).hasMessageContaining("iss");
    }

    @Test
    void rejectsATokenMeantForAnotherAudience() {
        String token = TestJwts.token(c -> c.audience(List.of("billing-api")));

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class).hasMessageContaining("aud");
    }

    @Test
    void rejectsATokenWithoutSubject() {
        String token = TestJwts.token(c -> c.subject(" "));

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class).hasMessageContaining("sub");
    }

    @Test
    void rejectsATokenSignedByAnUntrustedKey() {
        String token = TestJwts.signedByStranger("agent-7", List.of("ADMIN"));

        assertThatThrownBy(() -> decoder.decode(token)).isInstanceOf(JwtException.class);
    }

    /** Algorithm confusion: an HMAC token "signed" with the public key must not pass as RS256. */
    @Test
    void rejectsAnHmacTokenEvenIfKeyedWithThePublicKey() throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(JwtSettings.DEFAULT_ISSUER).audience(JwtSettings.DEFAULT_AUDIENCE).subject("mallory")
                .claim(TripPulseClaims.ROLES, List.of("ADMIN"))
                .expirationTime(Date.from(Instant.now().plusSeconds(600))).build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
        jwt.sign(new MACSigner(java.util.Arrays.copyOf(TestJwts.publicKey().getEncoded(), 64)));

        assertThatThrownBy(() -> decoder.decode(jwt.serialize())).isInstanceOf(JwtException.class);
    }

    @Test
    void readsAPemPublicKeyFromALocation(@TempDir Path dir) throws Exception {
        Path pem = dir.resolve("issuer.pub.pem");
        Files.writeString(pem, TestJwts.publicKeyPem());
        JwtSettings settings = new JwtSettings(null, new FileSystemResource(pem), JwtSettings.DEFAULT_ISSUER,
                JwtSettings.DEFAULT_AUDIENCE, Duration.ofSeconds(30));

        JwtDecoder fromPem = TripPulseJwtDecoders.from(settings);

        assertThat(fromPem.decode(TestJwts.token("agent-7", List.of("AGENT"))).getSubject()).isEqualTo("agent-7");
    }

    @Test
    void refusesToStartWithoutAKeySource() {
        assertThatThrownBy(() -> TripPulseJwtDecoders.from(JwtSettings.defaults()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("jwk-set-uri");
    }
}
