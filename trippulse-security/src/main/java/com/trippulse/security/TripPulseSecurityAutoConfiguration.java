package com.trippulse.security;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.security.oauth2.resource.servlet.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * Wires the shared pieces into every service that has this module on its classpath. A service
 * (or a test) that defines its own {@link JwtDecoder} replaces the one built from settings: the ops
 * dashboard checks its own tokens with its signing key instead of calling itself over HTTP.
 *
 * <p>Runs before Boot's security auto-configurations so that, with a {@link JwtDecoder} present,
 * Boot does not also create a default user with a generated password.
 */
@AutoConfiguration(before = {SecurityAutoConfiguration.class, UserDetailsServiceAutoConfiguration.class,
        OAuth2ResourceServerAutoConfiguration.class})
@ConditionalOnClass(JwtDecoder.class)
@EnableConfigurationProperties(JwtSettings.class)
public class TripPulseSecurityAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    JwtDecoder jwtDecoder(JwtSettings settings) {
        return TripPulseJwtDecoders.from(settings);
    }

    @Bean
    @ConditionalOnMissingBean
    RolesAuthenticationConverter rolesAuthenticationConverter() {
        return new RolesAuthenticationConverter();
    }

    @Bean
    @ConditionalOnMissingBean
    ApiSecurity apiSecurity(RolesAuthenticationConverter converter) {
        return new ApiSecurity(converter);
    }
}
