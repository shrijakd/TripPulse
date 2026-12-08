package com.trippulse.dashboard.adapter.out.security;

import com.trippulse.dashboard.application.port.out.OperatorDirectory;
import com.trippulse.dashboard.domain.Operator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Accounts from configuration, for the demo. Passwords are BCrypt-hashed once at startup; only the
 * hashes are kept here. An account configured without a password is skipped with a warning, so a
 * forgotten environment variable cannot create an account anyone can enter.
 */
public final class ConfiguredOperatorDirectory implements OperatorDirectory {

    private static final Logger log = LoggerFactory.getLogger(ConfiguredOperatorDirectory.class);
    private static final int MIN_PASSWORD = 8;

    public record Entry(String username, String name, String password, List<String> roles) {

        @Override
        public String toString() {
            return "Entry[" + username + "]";
        }
    }

    private final BCryptPasswordEncoder encoder;
    private final Map<String, Account> accounts = new LinkedHashMap<>();
    private final String dummyHash;

    public ConfiguredOperatorDirectory(List<Entry> entries, int bcryptStrength) {
        this.encoder = new BCryptPasswordEncoder(bcryptStrength);
        this.dummyHash = encoder.encode("not-a-real-password-" + System.nanoTime());
        Set<String> seen = new HashSet<>();
        for (Entry entry : entries) {
            String username = entry.username().trim().toLowerCase(Locale.ROOT);
            if (!seen.add(username)) {
                throw new IllegalArgumentException("dashboard user '" + username + "' is configured twice");
            }
            if (entry.password() == null || entry.password().isBlank()) {
                log.warn("Dashboard user '{}' has no password configured and cannot sign in", username);
                continue;
            }
            if (entry.password().length() < MIN_PASSWORD) {
                throw new IllegalArgumentException("the password of dashboard user '" + username
                        + "' is shorter than " + MIN_PASSWORD + " characters");
            }
            Operator operator = new Operator(username, entry.name(), new HashSet<>(entry.roles()));
            accounts.put(username, new Account(operator, encoder.encode(entry.password())));
        }
        if (accounts.isEmpty()) {
            log.warn("No dashboard user can sign in: set DASHBOARD_AGENT_PASSWORD and/or DASHBOARD_ADMIN_PASSWORD");
        } else {
            log.info("Dashboard users: {}", accounts.values().stream()
                    .map(a -> a.operator().username() + " " + a.operator().roles()).toList());
        }
    }

    @Override
    public Optional<Account> find(String username) {
        return username == null ? Optional.empty() : Optional.ofNullable(accounts.get(username.trim().toLowerCase(Locale.ROOT)));
    }

    @Override
    public boolean passwordMatches(Account account, String password) {
        return encoder.matches(password, account.passwordHash());
    }

    @Override
    public void simulatePasswordCheck(String password) {
        encoder.matches(password, dummyHash);
    }
}
