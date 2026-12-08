package com.trippulse.dashboard.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.time.Duration;
import java.util.List;

@Validated
@ConfigurationProperties("trippulse.dashboard")
public record DashboardProperties(@DefaultValue("250ms") Duration flushInterval,
                                  @DefaultValue("200") int maxEntitiesPerDelta,
                                  @DefaultValue("24h") Duration replayWindow,
                                  @Valid @NotNull Limits limits,
                                  @DefaultValue List<String> allowedOrigins,
                                  @NotNull URI orchestratorUrl,
                                  @NotNull URI commsUrl,
                                  @DefaultValue("5s") Duration downstreamTimeout,
                                  @Valid @NotNull Token token,
                                  @Valid @NotNull Login login,
                                  @DefaultValue List<@Valid User> users) {

    public record Limits(@DefaultValue("5000") int maxBookings,
                         @DefaultValue("5") int sagasPerBooking,
                         @DefaultValue("15") int timelineLength,
                         @DefaultValue("6h") Duration disruptionRetention) {
    }

    /** @param privateKeyLocation a Spring resource location (file:, classpath:) of a PEM key; blank for a key per start */
    public record Token(@DefaultValue("60m") Duration ttl, String privateKeyLocation) {
    }

    public record Login(@DefaultValue("5") int maxFailures, @DefaultValue("5m") Duration window) {
    }

    /** A demo account. The password is hashed at startup; sign-in checks only ever see the hash. */
    public record User(@NotEmpty String username, String name, String password, @NotEmpty List<String> roles) {

        @Override
        public String toString() {
            return "User[" + username + ", roles=" + roles + "]";
        }
    }
}
