package com.trippulse.security;

import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * The filter chain every TripPulse API shares. Services pass only their own access rules:
 *
 * <pre>{@code
 * @Bean
 * SecurityFilterChain api(HttpSecurity http, ApiSecurity security) throws Exception {
 *     return security.build(http, rules -> rules
 *             .requestMatchers(HttpMethod.GET, "/api/v1/sagas/**").hasRole(Roles.AGENT)
 *             .requestMatchers("/api/v1/chaos/**").hasRole(Roles.ADMIN));
 * }
 * }</pre>
 *
 * What is fixed for all services:
 * <ul>
 *   <li>Stateless: no HTTP session, no cookies. Bearer tokens only, so there is nothing for a
 *       cross-site request to ride on and CSRF protection is not needed.</li>
 *   <li>Health, info and Prometheus endpoints are open (probes and scrapers carry no token); every
 *       other actuator endpoint needs an admin.</li>
 *   <li>Anything the service did not mention needs a valid token (deny by default would also be
 *       reasonable; "authenticated" keeps new read endpoints usable by agents).</li>
 * </ul>
 */
public final class ApiSecurity {

    public static final String[] OPEN_ACTUATOR = {
            "/actuator/health", "/actuator/health/**", "/actuator/info", "/actuator/prometheus"};

    private final RolesAuthenticationConverter converter;

    public ApiSecurity(RolesAuthenticationConverter converter) {
        this.converter = converter;
    }

    public SecurityFilterChain build(HttpSecurity http,
                                     Customizer<AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry> rules)
            throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .oauth2ResourceServer(o -> o.jwt(jwt -> jwt.jwtAuthenticationConverter(converter)))
                .authorizeHttpRequests(authorize -> {
                    authorize.requestMatchers(OPEN_ACTUATOR).permitAll();
                    authorize.requestMatchers("/actuator/**").hasRole(Roles.ADMIN);
                    // Error dispatches are authorised too: keep a 404 a 404 instead of turning it into a 401.
                    authorize.requestMatchers("/error").permitAll();
                    rules.customize(authorize);
                    authorize.anyRequest().authenticated();
                });
        return http.build();
    }
}
