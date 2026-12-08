package com.trippulse.supplier.config;

import com.trippulse.security.ApiSecurity;
import com.trippulse.security.Roles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * <ul>
 *   <li>The supplier API is called by the rebooking orchestrator, service to service, with no user
 *       behind the call. It stays open on the internal network (a Kubernetes NetworkPolicy limits
 *       it to the orchestrator); a client-credentials token would be the next step.</li>
 *   <li>Chaos switches break suppliers on purpose: anyone with the agent role may look, only an
 *       admin may change them.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain api(HttpSecurity http, ApiSecurity security) throws Exception {
        return security.build(http, rules -> rules
                .requestMatchers("/api/v1/suppliers/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/chaos/**").hasRole(Roles.AGENT)
                .requestMatchers("/api/v1/chaos/**").hasRole(Roles.ADMIN));
    }
}
