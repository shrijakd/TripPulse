package com.trippulse.dashboard.adapter.in.web;

import com.trippulse.dashboard.application.LoginService;
import com.trippulse.dashboard.application.LoginService.Rejected;
import com.trippulse.dashboard.application.LoginService.Success;
import com.trippulse.dashboard.application.LoginService.Throttled;
import com.trippulse.security.Roles;
import com.trippulse.security.TripPulseClaims;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Sign-in for the dashboard (and for curl): a username and password in, a bearer token out. The
 * token goes in the {@code Authorization} header of every API call and in the STOMP CONNECT frame.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public record LoginRequest(String username, String password) {

        @Override
        public String toString() {
            return "LoginRequest[" + username + "]";
        }
    }

    public record UserView(String username, String name, List<String> roles) {

        static UserView of(String username, String name, Set<String> roles) {
            return new UserView(username, name, roles.stream().sorted().toList());
        }
    }

    public record LoginResponse(String accessToken, String tokenType, Instant expiresAt, UserView user) {
    }

    public record Me(UserView user, Instant expiresAt) {
    }

    private final LoginService logins;
    private final Clock clock;

    public AuthController(LoginService logins, Clock clock) {
        this.logins = logins;
        this.clock = clock;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request, HttpServletRequest http) {
        // The direct peer: behind a proxy set server.forward-headers-strategy so this is the client.
        String address = http.getRemoteAddr();
        return switch (logins.login(request.username(), request.password(), address)) {
            case Success s -> ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(new LoginResponse(s.token().value(), "Bearer", s.token().expiresAt(),
                            UserView.of(s.operator().username(), s.operator().displayName(), s.operator().roles())));
            case Rejected r -> problem(HttpStatus.UNAUTHORIZED, "Unknown user or wrong password", null);
            case Throttled t -> {
                long seconds = Math.max(1, Duration.between(clock.instant(), t.retryAfter()).toSeconds() + 1);
                yield problem(HttpStatus.TOO_MANY_REQUESTS, "Too many failed sign-ins; try again later", seconds);
            }
        };
    }

    /** Who the token belongs to: the UI calls this to restore a session from a stored token. */
    @GetMapping("/me")
    public Me me(@AuthenticationPrincipal Jwt jwt) {
        Set<String> roles = Roles.effective(jwt.getClaimAsStringList(TripPulseClaims.ROLES));
        String name = jwt.getClaimAsString(TripPulseClaims.NAME);
        return new Me(UserView.of(jwt.getSubject(), name == null ? jwt.getSubject() : name, roles), jwt.getExpiresAt());
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String detail, Long retryAfterSeconds) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(status).cacheControl(CacheControl.noStore());
        if (retryAfterSeconds != null) {
            response.header(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds));
        }
        return response.body(ProblemDetail.forStatusAndDetail(status, detail));
    }
}
