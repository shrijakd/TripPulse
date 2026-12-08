package com.trippulse.orchestrator.config;

import com.trippulse.security.ApiSecurity;
import com.trippulse.security.Roles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Every saga endpoint needs an agent (admins are agents too). The one admin-only action, retrying a
 * saga that ended in manual review, depends on the saga's state, so the application service
 * enforces it rather than a URL rule.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain api(HttpSecurity http, ApiSecurity security) throws Exception {
        return security.build(http, rules -> rules.requestMatchers("/api/v1/**").hasRole(Roles.AGENT));
    }
}
