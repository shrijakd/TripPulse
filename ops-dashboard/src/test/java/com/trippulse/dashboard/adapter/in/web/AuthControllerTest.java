package com.trippulse.dashboard.adapter.in.web;

import com.trippulse.dashboard.adapter.out.security.SigningKey;
import com.trippulse.dashboard.application.LoginService;
import com.trippulse.dashboard.application.port.out.AccessTokenIssuer.IssuedToken;
import com.trippulse.dashboard.config.SecurityConfig;
import com.trippulse.dashboard.domain.Operator;
import com.trippulse.security.test.TestJwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuthController.class, JwksController.class})
@Import({SecurityConfig.class, TestJwts.Decoder.class, AuthControllerTest.Beans.class})
class AuthControllerTest {

    static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    @TestConfiguration
    static class Beans {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }

        @Bean
        SigningKey signingKey() {
            return SigningKey.generate();
        }
    }

    @Autowired
    MockMvc mvc;

    @MockitoBean
    LoginService logins;

    @Test
    void signingInNeedsNoTokenAndReturnsOne() throws Exception {
        when(logins.login(eq("agent"), eq("agent-pass-1"), anyString())).thenReturn(new LoginService.Success(
                new Operator("agent", "Demo Agent", Set.of("AGENT")), new IssuedToken("jwt-value", NOW.plusSeconds(3600))));

        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"agent\",\"password\":\"agent-pass-1\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.accessToken").value("jwt-value"))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresAt").value("2026-12-07T11:00:00Z"))
                .andExpect(jsonPath("$.user.roles[0]").value("AGENT"))
                .andExpect(jsonPath("$.user.name").value("Demo Agent"));
    }

    @Test
    void aWrongPasswordIs401WithoutSayingWhichPartWasWrong() throws Exception {
        when(logins.login(any(), any(), anyString())).thenReturn(new LoginService.Rejected());

        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"nobody\",\"password\":\"x\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Unknown user or wrong password"));
    }

    @Test
    void throttledSignInsAre429WithRetryAfter() throws Exception {
        when(logins.login(any(), any(), anyString())).thenReturn(new LoginService.Throttled(NOW.plusSeconds(120)));

        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"agent\",\"password\":\"x\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "121"));
    }

    @Test
    void meDescribesTheTokenHolder() throws Exception {
        mvc.perform(get("/api/v1/auth/me").header(HttpHeaders.AUTHORIZATION, TestJwts.admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.username").value(TestJwts.ADMIN_USER))
                .andExpect(jsonPath("$.user.roles.length()").value(2))
                .andExpect(jsonPath("$.expiresAt").exists());
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void theKeySetIsOpenAndCacheable() throws Exception {
        mvc.perform(get(JwksController.PATH))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("max-age=300")))
                .andExpect(jsonPath("$.keys[0].kty").value("RSA"))
                .andExpect(jsonPath("$.keys[0].d").doesNotExist());
    }

    @Test
    void responsesCarryAStrictContentSecurityPolicy() throws Exception {
        mvc.perform(get(JwksController.PATH))
                .andExpect(header().string("Content-Security-Policy", SecurityConfig.CONTENT_SECURITY_POLICY))
                .andExpect(header().string("Content-Security-Policy", not(containsString("unsafe-inline"))))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"));
    }

    @Test
    void theUiIsOpenButAnUnknownApiIsNot() throws Exception {
        // Open: 200 when the built UI is on the classpath, 404 when it is not; never 401.
        mvc.perform(get("/index.html")).andExpect(result ->
                org.assertj.core.api.Assertions.assertThat(result.getResponse().getStatus()).isIn(200, 404));
        mvc.perform(head("/index.html")).andExpect(result ->
                org.assertj.core.api.Assertions.assertThat(result.getResponse().getStatus()).isIn(200, 404));
        mvc.perform(get("/api/v1/whatever")).andExpect(status().isUnauthorized());
    }
}
