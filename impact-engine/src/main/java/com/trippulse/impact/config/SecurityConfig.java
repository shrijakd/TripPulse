package com.trippulse.impact.config;

import com.trippulse.security.ApiSecurity;
import com.trippulse.security.Roles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/** The impact state API is read-only and for agents. */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain api(HttpSecurity http, ApiSecurity security) throws Exception {
        return security.build(http, rules -> rules.requestMatchers("/api/v1/**").hasRole(Roles.AGENT));
    }
}
