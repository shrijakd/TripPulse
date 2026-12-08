package com.trippulse.dashboard.application.port.out;

import com.trippulse.dashboard.domain.Operator;

import java.util.Optional;

/** Who may sign in, and how to check their password. */
public interface OperatorDirectory {

    Optional<Account> find(String username);

    /** Constant-ish cost whether or not the account exists (see LoginService). */
    boolean passwordMatches(Account account, String password);

    /** Burns the same work as a real check, for unknown users: response time must not reveal who exists. */
    void simulatePasswordCheck(String password);

    record Account(Operator operator, String passwordHash) {
    }
}
