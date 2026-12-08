package com.trippulse.security;

import com.trippulse.security.test.TestJwts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The shared chain, end to end through a tiny app: who gets in, and with what status code. */
@SpringBootTest(classes = ApiSecurityTest.App.class, properties = "management.endpoints.web.exposure.include=health,info,metrics")
@AutoConfigureMockMvc
class ApiSecurityTest {

    @Autowired
    MockMvc mvc;

    @Test
    void noTokenIs401WithABearerChallenge() throws Exception {
        mvc.perform(get("/api/things"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, org.hamcrest.Matchers.startsWith("Bearer")));
    }

    @Test
    void anAgentCanRead() throws Exception {
        mvc.perform(get("/api/things").header(HttpHeaders.AUTHORIZATION, TestJwts.agent()))
                .andExpect(status().isOk())
                .andExpect(content().string(TestJwts.AGENT_USER));
    }

    @Test
    void anAgentCannotUseAnAdminEndpoint() throws Exception {
        mvc.perform(post("/api/danger").header(HttpHeaders.AUTHORIZATION, TestJwts.agent()))
                .andExpect(status().isForbidden());
    }

    @Test
    void anAdminIsAlsoAnAgent() throws Exception {
        mvc.perform(get("/api/things").header(HttpHeaders.AUTHORIZATION, TestJwts.admin())).andExpect(status().isOk());
        mvc.perform(post("/api/danger").header(HttpHeaders.AUTHORIZATION, TestJwts.admin())).andExpect(status().isOk());
    }

    @Test
    void aTokenWithoutRolesIsAuthenticatedButAllowedNothingProtected() throws Exception {
        mvc.perform(get("/api/things").header(HttpHeaders.AUTHORIZATION, TestJwts.noRoles()))
                .andExpect(status().isForbidden());
    }

    @Test
    void anExpiredOrForeignTokenIs401() throws Exception {
        Instant past = Instant.now().minusSeconds(3600);
        String expired = TestJwts.bearer(TestJwts.token(c -> c.issuedAt(past.minusSeconds(60)).expiresAt(past)));
        mvc.perform(get("/api/things").header(HttpHeaders.AUTHORIZATION, expired)).andExpect(status().isUnauthorized());

        String foreign = TestJwts.bearer(TestJwts.signedByStranger("x", List.of("ADMIN")));
        mvc.perform(get("/api/things").header(HttpHeaders.AUTHORIZATION, foreign)).andExpect(status().isUnauthorized());
    }

    @Test
    void healthIsOpenButOtherActuatorEndpointsNeedAnAdmin() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/metrics").header(HttpHeaders.AUTHORIZATION, TestJwts.agent()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/actuator/metrics").header(HttpHeaders.AUTHORIZATION, TestJwts.admin()))
                .andExpect(status().isOk());
    }

    @Test
    void unmappedPathsStillNeedAToken() throws Exception {
        mvc.perform(get("/api/unmapped")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/unmapped").header(HttpHeaders.AUTHORIZATION, TestJwts.agent()))
                .andExpect(status().isNotFound());
    }

    @SpringBootApplication
    @Import(TestJwts.Decoder.class)
    static class App {

        @Bean
        SecurityFilterChain api(HttpSecurity http, ApiSecurity security) throws Exception {
            return security.build(http, rules -> rules
                    .requestMatchers(HttpMethod.GET, "/api/things").hasRole(Roles.AGENT)
                    .requestMatchers("/api/danger").hasRole(Roles.ADMIN));
        }

        @RestController
        static class Things {

            @GetMapping("/api/things")
            String things(@AuthenticationPrincipal Jwt jwt) {
                return jwt.getSubject();
            }

            @PostMapping("/api/danger")
            String danger() {
                return "done";
            }
        }
    }
}
