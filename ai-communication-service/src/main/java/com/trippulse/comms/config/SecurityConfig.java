package com.trippulse.comms.config;

import com.trippulse.security.ApiSecurity;
import com.trippulse.security.Roles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Messages hold customer names and trip details: every endpoint needs an agent. Preview is a POST
 * but changes nothing, so it needs no more than reading does.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain api(HttpSecurity http, ApiSecurity security) throws Exception {
        return security.build(http, rules -> rules.requestMatchers("/api/v1/**").hasRole(Roles.AGENT));
    }
}
