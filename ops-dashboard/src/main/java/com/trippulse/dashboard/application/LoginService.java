package com.trippulse.dashboard.application;

import com.trippulse.dashboard.application.port.out.AccessTokenIssuer;
import com.trippulse.dashboard.application.port.out.AccessTokenIssuer.IssuedToken;
import com.trippulse.dashboard.application.port.out.DashboardMetrics;
import com.trippulse.dashboard.application.port.out.OperatorDirectory;
import com.trippulse.dashboard.application.port.out.OperatorDirectory.Account;
import com.trippulse.dashboard.domain.Operator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;

/**
 * Password sign-in that hands out an access token.
 * <ul>
 *   <li>One answer for "no such user" and "wrong password", and the same amount of hashing work
 *       for both, so neither the message nor the timing reveals which usernames exist.</li>
 *   <li>Repeated failures from one address for one username are throttled.</li>
 *   <li>Every attempt is logged without the password.</li>
 * </ul>
 */
public final class LoginService {

    private static final Logger log = LoggerFactory.getLogger(LoginService.class);
    private static final int MAX_USERNAME = 100;
    private static final int MAX_PASSWORD = 200;

    public sealed interface Result {
    }

    public record Success(Operator operator, IssuedToken token) implements Result {
    }

    public record Rejected() implements Result {
    }

    public record Throttled(Instant retryAfter) implements Result {
    }

    private final OperatorDirectory directory;
    private final AccessTokenIssuer issuer;
    private final LoginThrottle throttle;
    private final DashboardMetrics metrics;
    private final Clock clock;

    public LoginService(OperatorDirectory directory, AccessTokenIssuer issuer, LoginThrottle throttle,
                        DashboardMetrics metrics, Clock clock) {
        this.directory = directory;
        this.issuer = issuer;
        this.throttle = throttle;
        this.metrics = metrics;
        this.clock = clock;
    }

    public Result login(String username, String password, String clientAddress) {
        Instant now = clock.instant();
        String user = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        String key = LoginThrottle.key(user, clientAddress);
        Optional<Instant> blocked = throttle.blockedUntil(key, now);
        if (blocked.isPresent()) {
            log.warn("Sign-in throttled for user '{}' from {}", printable(user), clientAddress);
            metrics.login("throttled");
            return new Throttled(blocked.get());
        }
        if (user.isEmpty() || user.length() > MAX_USERNAME || password == null || password.isEmpty()
                || password.length() > MAX_PASSWORD) {
            return reject(user, key, clientAddress, now);
        }
        Optional<Account> account = directory.find(user);
        boolean ok;
        if (account.isPresent()) {
            ok = directory.passwordMatches(account.get(), password);
        } else {
            directory.simulatePasswordCheck(password);
            ok = false;
        }
        if (!ok) {
            return reject(user, key, clientAddress, now);
        }
        throttle.succeeded(key);
        Operator operator = account.get().operator();
        IssuedToken token = issuer.issue(operator, now);
        log.info("Signed in: '{}' {} from {}", operator.username(), operator.roles(), clientAddress);
        metrics.login("ok");
        return new Success(operator, token);
    }

    private Result reject(String user, String key, String clientAddress, Instant now) {
        throttle.failed(key, now);
        log.warn("Sign-in rejected for user '{}' from {}", printable(user), clientAddress);
        metrics.login("rejected");
        return new Rejected();
    }

    /** Usernames come from the request: keep log lines single-line and short. */
    private static String printable(String user) {
        String clean = user.replaceAll("[^A-Za-z0-9._@-]", "?");
        return clean.length() > 40 ? clean.substring(0, 40) + "..." : clean;
    }
}
