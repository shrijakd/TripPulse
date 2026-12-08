package com.trippulse.ingestion.config;

import com.trippulse.security.ApiSecurity;
import com.trippulse.security.Roles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * <ul>
 *   <li>Feed webhooks are called by airlines, weather services and suppliers, not by people, so
 *       they carry no user token. In production each partner would sign its requests (HMAC) or
 *       call through a gateway with mTLS; here they stay open on the internal network.</li>
 *   <li>The simulator moves the whole system: reading scenarios needs an agent, playing one or
 *       seeding bookings needs an admin.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain api(HttpSecurity http, ApiSecurity security) throws Exception {
        return security.build(http, rules -> rules
                .requestMatchers("/api/v1/feeds/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/simulator/**").hasRole(Roles.AGENT)
                .requestMatchers("/api/v1/simulator/**").hasRole(Roles.ADMIN));
    }
}
