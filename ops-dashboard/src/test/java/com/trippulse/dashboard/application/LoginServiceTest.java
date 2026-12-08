package com.trippulse.dashboard.application;

import com.trippulse.dashboard.application.LoginService.Rejected;
import com.trippulse.dashboard.application.LoginService.Success;
import com.trippulse.dashboard.application.LoginService.Throttled;
import com.trippulse.dashboard.application.port.out.AccessTokenIssuer.IssuedToken;
import com.trippulse.dashboard.application.port.out.DashboardMetrics;
import com.trippulse.dashboard.application.port.out.OperatorDirectory;
import com.trippulse.dashboard.domain.Operator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class LoginServiceTest {

    final Clock clock = Clock.fixed(Instant.parse("2026-12-07T10:00:00Z"), ZoneOffset.UTC);
    final List<String> checks = new ArrayList<>();

    final OperatorDirectory directory = new OperatorDirectory() {
        final Account agent = new Account(new Operator("agent", "Demo Agent", Set.of("AGENT")), "hash");

        @Override
        public Optional<Account> find(String username) {
            return "agent".equals(username) ? Optional.of(agent) : Optional.empty();
        }

        @Override
        public boolean passwordMatches(Account account, String password) {
            checks.add("real");
            return "correct horse".equals(password);
        }

        @Override
        public void simulatePasswordCheck(String password) {
            checks.add("simulated");
        }
    };

    final LoginService service = new LoginService(directory,
            (operator, now) -> new IssuedToken("token-for-" + operator.username(), now.plus(Duration.ofHours(1))),
            new LoginThrottle(3, Duration.ofMinutes(5), 100), DashboardMetrics.NOOP, clock);

    @Test
    void theRightPasswordGetsATokenWhateverTheCaseOfTheUsername() {
        LoginService.Result result = service.login(" Agent ", "correct horse", "10.0.0.1");

        assertThat(result).isInstanceOfSatisfying(Success.class, s -> {
            assertThat(s.token().value()).isEqualTo("token-for-agent");
            assertThat(s.operator().roles()).containsExactly("AGENT");
        });
    }

    @Test
    void anUnknownUserAndAWrongPasswordLookTheSameAndCostTheSame() {
        assertThat(service.login("agent", "wrong", "10.0.0.1")).isInstanceOf(Rejected.class);
        assertThat(service.login("nobody", "wrong", "10.0.0.1")).isInstanceOf(Rejected.class);
        assertThat(checks).containsExactly("real", "simulated");
    }

    @Test
    void blankOrOversizedInputIsRejectedWithoutTouchingTheDirectory() {
        assertThat(service.login("", "x", "a")).isInstanceOf(Rejected.class);
        assertThat(service.login(null, null, "a")).isInstanceOf(Rejected.class);
        assertThat(service.login("agent", "x".repeat(201), "a")).isInstanceOf(Rejected.class);
        assertThat(checks).isEmpty();
    }

    @Test
    void repeatedFailuresAreThrottledEvenWithTheRightPassword() {
        for (int i = 0; i < 3; i++) {
            service.login("agent", "wrong", "10.0.0.1");
        }
        assertThat(service.login("agent", "correct horse", "10.0.0.1")).isInstanceOfSatisfying(Throttled.class,
                t -> assertThat(t.retryAfter()).isEqualTo(clock.instant().plus(Duration.ofMinutes(5))));
        assertThat(service.login("agent", "correct horse", "10.0.0.2")).isInstanceOf(Success.class);
    }
}
