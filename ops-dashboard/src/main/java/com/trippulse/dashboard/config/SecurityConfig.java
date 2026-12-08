package com.trippulse.dashboard.config;

import com.trippulse.dashboard.adapter.in.web.JwksController;
import com.trippulse.security.ApiSecurity;
import com.trippulse.security.Roles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

/**
 * Open: the UI's static files, sign-in, the public key and the WebSocket handshake (its STOMP
 * CONNECT is authenticated by StompAuthInterceptor). Everything under /api/v1/ops needs an agent.
 * The orchestrator decides again, from the same token, whether an action is allowed.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    /**
     * Only this origin's scripts, styles and connections; no inline script or style, no framing.
     * {@code 'self'} in connect-src covers ws:// and wss:// to the same host in current browsers.
     */
    public static final String CONTENT_SECURITY_POLICY = "default-src 'self'; script-src 'self'; style-src 'self'; "
            + "img-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'none'; "
            + "frame-ancestors 'none'; form-action 'self'";

    /** The built UI: a single page, its hashed assets and the icon. */
    static final String[] UI = {"/", "/index.html", "/assets/**", "/favicon.svg"};

    @Bean
    SecurityFilterChain api(HttpSecurity http, ApiSecurity security) throws Exception {
        http.headers(headers -> headers
                .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                .frameOptions(frame -> frame.deny()));
        return security.build(http, rules -> rules
                .requestMatchers(HttpMethod.GET, UI).permitAll()
                .requestMatchers(HttpMethod.HEAD, UI).permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/login").permitAll()
                .requestMatchers(HttpMethod.GET, JwksController.PATH).permitAll()
                .requestMatchers("/ws", "/ws/**").permitAll()
                .requestMatchers("/api/v1/ops/**").hasRole(Roles.AGENT));
    }
}
