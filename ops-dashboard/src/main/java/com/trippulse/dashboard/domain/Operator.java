package com.trippulse.dashboard.domain;

import com.trippulse.security.Roles;

import java.util.Objects;
import java.util.Set;

/** A person who signs in to the dashboard. */
public record Operator(String username, String displayName, Set<String> roles) {

    public Operator {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("username is required");
        }
        displayName = displayName == null || displayName.isBlank() ? username : displayName;
        roles = Set.copyOf(Roles.effective(Objects.requireNonNull(roles, "roles")));
        if (roles.isEmpty()) {
            throw new IllegalArgumentException("operator " + username + " has no known role (AGENT or ADMIN)");
        }
    }

    public boolean isAdmin() {
        return roles.contains(Roles.ADMIN);
    }
}
