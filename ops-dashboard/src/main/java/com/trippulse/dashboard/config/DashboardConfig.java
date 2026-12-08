package com.trippulse.dashboard.config;

import com.trippulse.dashboard.adapter.in.kafka.OpsEventListener;
import com.trippulse.dashboard.adapter.in.ws.ExpiringSessions;
import com.trippulse.dashboard.adapter.in.ws.StompAuthInterceptor;
import com.trippulse.dashboard.adapter.out.http.RestDownstream;
import com.trippulse.dashboard.adapter.out.metrics.MicrometerDashboardMetrics;
import com.trippulse.dashboard.adapter.out.security.ConfiguredOperatorDirectory;
import com.trippulse.dashboard.adapter.out.security.JwtAccessTokenIssuer;
import com.trippulse.dashboard.adapter.out.security.SigningKey;
import com.trippulse.dashboard.adapter.out.ws.StompOpsPublisher;
import com.trippulse.dashboard.application.LoginService;
import com.trippulse.dashboard.application.LoginThrottle;
import com.trippulse.dashboard.application.OpsProjection;
import com.trippulse.dashboard.application.OverrideService;
import com.trippulse.dashboard.application.port.out.Downstream;
import com.trippulse.dashboard.application.port.out.OperatorDirectory;
import com.trippulse.dashboard.domain.OpsView;
import com.trippulse.security.JwtSettings;
import com.trippulse.security.RolesAuthenticationConverter;
import com.trippulse.security.TripPulseJwtDecoders;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ResourceLoader;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.util.List;

@Configuration(proxyBeanMethods = false)
class DashboardConfig {

    private static final int BCRYPT_STRENGTH = 10;
    private static final int THROTTLE_MAX_TRACKED = 10_000;

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    // --- tokens ------------------------------------------------------------------------------

    @Bean
    SigningKey signingKey(DashboardProperties properties, ResourceLoader resources) {
        String location = properties.token().privateKeyLocation();
        return location == null || location.isBlank() ? SigningKey.generate() : SigningKey.fromPem(resources.getResource(location));
    }

    /** The dashboard checks its own tokens with its key in memory, not by fetching its own JWK set. */
    @Bean
    JwtDecoder jwtDecoder(SigningKey key, JwtSettings settings) {
        return TripPulseJwtDecoders.withPublicKey(key.publicKey(), settings);
    }

    @Bean
    JwtAccessTokenIssuer accessTokenIssuer(SigningKey key, JwtSettings settings, DashboardProperties properties) {
        return new JwtAccessTokenIssuer(key, settings, properties.token().ttl());
    }

    @Bean
    OperatorDirectory operatorDirectory(DashboardProperties properties) {
        List<ConfiguredOperatorDirectory.Entry> entries = properties.users().stream()
                .map(u -> new ConfiguredOperatorDirectory.Entry(u.username(), u.name(), u.password(), u.roles()))
                .toList();
        return new ConfiguredOperatorDirectory(entries, BCRYPT_STRENGTH);
    }

    @Bean
    LoginService loginService(OperatorDirectory directory, JwtAccessTokenIssuer issuer, DashboardProperties properties,
                              MicrometerDashboardMetrics metrics, Clock clock) {
        LoginThrottle throttle = new LoginThrottle(properties.login().maxFailures(), properties.login().window(),
                THROTTLE_MAX_TRACKED);
        return new LoginService(directory, issuer, throttle, metrics, clock);
    }

    // --- live view ---------------------------------------------------------------------------

    @Bean
    MicrometerDashboardMetrics dashboardMetrics(MeterRegistry registry) {
        return new MicrometerDashboardMetrics(registry);
    }

    @Bean
    OpsProjection opsProjection(DashboardProperties properties, SimpMessagingTemplate brokerMessagingTemplate,
                                MicrometerDashboardMetrics metrics, Clock clock) {
        DashboardProperties.Limits l = properties.limits();
        OpsView view = new OpsView(new OpsView.Limits(l.maxBookings(), l.sagasPerBooking(), l.timelineLength(),
                l.disruptionRetention()));
        OpsProjection projection = new OpsProjection(view, new StompOpsPublisher(brokerMessagingTemplate), metrics, clock,
                properties.maxEntitiesPerDelta());
        metrics.watch(projection);
        return projection;
    }

    @Bean
    OpsEventListener opsEventListener(OpsProjection projection, DashboardProperties properties, Clock clock) {
        return new OpsEventListener(projection, properties.replayWindow(), clock);
    }

    @Bean
    ExpiringSessions expiringSessions(Clock clock) {
        return new ExpiringSessions(clock);
    }

    @Bean
    StompAuthInterceptor stompAuthInterceptor(JwtDecoder decoder, RolesAuthenticationConverter converter, Clock clock) {
        return new StompAuthInterceptor(decoder, converter, clock);
    }

    @Bean
    ThreadPoolTaskScheduler stompHeartbeatScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("stomp-heartbeat-");
        return scheduler;
    }

    @Bean
    LiveTicker liveTicker(OpsProjection projection, ExpiringSessions sessions, DashboardProperties properties) {
        return new LiveTicker(projection, sessions, properties.flushInterval());
    }

    // --- overrides ---------------------------------------------------------------------------

    @Bean
    Downstream downstream(RestClient.Builder builder, DashboardProperties properties) {
        return new RestDownstream(builder, properties.orchestratorUrl(), properties.commsUrl(),
                properties.downstreamTimeout());
    }

    @Bean
    OverrideService overrideService(Downstream downstream, MicrometerDashboardMetrics metrics) {
        return new OverrideService(downstream, metrics);
    }
}
