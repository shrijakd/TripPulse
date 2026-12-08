package com.trippulse.security.test;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.trippulse.security.JwtSettings;
import com.trippulse.security.Roles;
import com.trippulse.security.TripPulseClaims;
import com.trippulse.security.TripPulseJwtDecoders;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcBuilderCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Real, signed access tokens for tests, shared by every service through this module's test-jar.
 *
 * <p>The key pair is generated once per test JVM, so no private key is ever committed. Tests that
 * need a running service to accept these tokens import {@link Decoder}:
 *
 * <pre>{@code
 * @WebMvcTest(SagaController.class)
 * @Import({SecurityConfig.class, TestJwts.Decoder.class})
 * class SagaControllerTest {
 *     mvc.perform(get("/api/v1/sagas").header(AUTHORIZATION, TestJwts.agent()))
 * }</pre>
 */
public final class TestJwts {

    public static final String AGENT_USER = "agent.test";
    public static final String ADMIN_USER = "admin.test";

    private static final KeyPair KEYS = generate();
    private static final KeyPair OTHER_KEYS = generate();

    private TestJwts() {
    }

    /** {@code Authorization} header value for an agent. */
    public static String agent() {
        return bearer(token(AGENT_USER, List.of(Roles.AGENT)));
    }

    /** {@code Authorization} header value for an admin. */
    public static String admin() {
        return bearer(token(ADMIN_USER, List.of(Roles.ADMIN)));
    }

    /** A valid token with no TripPulse role: authenticated, but allowed nothing role-protected. */
    public static String noRoles() {
        return bearer(token("nobody.test", List.of()));
    }

    public static String bearer(String token) {
        return "Bearer " + token;
    }

    /**
     * Makes every call of an integration test's TestRestTemplate carry this Authorization header
     * (replacing one set earlier), e.g. {@code TestJwts.actAs(http, TestJwts.admin())}.
     */
    public static void actAs(TestRestTemplate http, String authorization) {
        var interceptors = http.getRestTemplate().getInterceptors();
        interceptors.removeIf(i -> i instanceof BearerHeader);
        interceptors.add(new BearerHeader(authorization));
    }

    private record BearerHeader(String value) implements ClientHttpRequestInterceptor {

        @Override
        public org.springframework.http.client.ClientHttpResponse intercept(org.springframework.http.HttpRequest request,
                byte[] body, org.springframework.http.client.ClientHttpRequestExecution execution) throws java.io.IOException {
            request.getHeaders().set(HttpHeaders.AUTHORIZATION, value);
            return execution.execute(request, body);
        }
    }

    public static String token(String subject, List<String> roles) {
        return token(claims -> claims.subject(subject).claim(TripPulseClaims.ROLES, roles));
    }

    /** A token valid for 15 minutes, with the defaults overridable through {@code customizer}. */
    public static String token(Consumer<JwtClaimsSet.Builder> customizer) {
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(JwtSettings.DEFAULT_ISSUER)
                .audience(List.of(JwtSettings.DEFAULT_AUDIENCE))
                .subject(AGENT_USER)
                .claim(TripPulseClaims.ROLES, List.of(Roles.AGENT))
                .issuedAt(now)
                .expiresAt(now.plus(Duration.ofMinutes(15)))
                .id(UUID.randomUUID().toString());
        customizer.accept(claims);
        return sign(claims.build(), KEYS);
    }

    /** Same shape as a real token, but signed by a key nobody trusts. */
    public static String signedByStranger(String subject, List<String> roles) {
        Instant now = Instant.now();
        return sign(JwtClaimsSet.builder().issuer(JwtSettings.DEFAULT_ISSUER).audience(List.of(JwtSettings.DEFAULT_AUDIENCE))
                .subject(subject).claim(TripPulseClaims.ROLES, roles).issuedAt(now)
                .expiresAt(now.plus(Duration.ofMinutes(15))).build(), OTHER_KEYS);
    }

    public static RSAPublicKey publicKey() {
        return (RSAPublicKey) KEYS.getPublic();
    }

    public static RSAPrivateKey privateKey() {
        return (RSAPrivateKey) KEYS.getPrivate();
    }

    /** The public key as PEM, for services configured with a public-key location. */
    public static String publicKeyPem() {
        String body = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(publicKey().getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + body + "\n-----END PUBLIC KEY-----\n";
    }

    /** A decoder with production validation rules that trusts the test key. */
    public static JwtDecoder decoder() {
        return TripPulseJwtDecoders.withPublicKey(publicKey(), JwtSettings.defaults());
    }

    /** Import into a Spring test so the service accepts {@link TestJwts} tokens. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Decoder {

        @Bean
        JwtDecoder jwtDecoder() {
            return decoder();
        }
    }

    /**
     * Every MockMvc request carries an agent token unless it sets its own Authorization header.
     * The token lives for 12 hours: Spring caches test contexts across classes, and a 15-minute
     * token baked into a cached context could expire in the middle of a long build.
     */
    @TestConfiguration(proxyBeanMethods = false)
    @Import(Decoder.class)
    public static class MockMvcAsAgent {

        @Bean
        MockMvcBuilderCustomizer actAsAgent() {
            String header = bearer(longLived(AGENT_USER, Roles.AGENT));
            return builder -> builder.defaultRequest(MockMvcRequestBuilders.get("/").header(HttpHeaders.AUTHORIZATION, header));
        }
    }

    /** Like {@link MockMvcAsAgent}, as an admin. */
    @TestConfiguration(proxyBeanMethods = false)
    @Import(Decoder.class)
    public static class MockMvcAsAdmin {

        @Bean
        MockMvcBuilderCustomizer actAsAdmin() {
            String header = bearer(longLived(ADMIN_USER, Roles.ADMIN));
            return builder -> builder.defaultRequest(MockMvcRequestBuilders.get("/").header(HttpHeaders.AUTHORIZATION, header));
        }
    }

    private static String longLived(String subject, String role) {
        Instant now = Instant.now();
        return token(c -> c.subject(subject).claim(TripPulseClaims.ROLES, List.of(role)).issuedAt(now)
                .expiresAt(now.plus(Duration.ofHours(12))));
    }

    private static String sign(JwtClaimsSet claims, KeyPair keys) {
        RSAKey jwk = new RSAKey.Builder((RSAPublicKey) keys.getPublic())
                .privateKey((RSAPrivateKey) keys.getPrivate())
                .keyID("test-" + Integer.toHexString(keys.getPublic().hashCode()))
                .build();
        NimbusJwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(jwk.getKeyID()).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    private static KeyPair generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
