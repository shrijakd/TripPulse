package com.trippulse.security;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * The two roles TripPulse knows. An admin can do everything an agent can, plus the risky actions
 * (retrying a saga that needs manual review, chaos switches, the scenario simulator).
 */
public final class Roles {

    public static final String AGENT = "AGENT";
    public static final String ADMIN = "ADMIN";

    private static final Set<String> KNOWN = Set.of(AGENT, ADMIN);

    private Roles() {
    }

    /**
     * The roles a token grants: known roles only (case-insensitive), and admin implies agent.
     * Unknown values are dropped rather than rejected, so a new role in the issuer cannot grant
     * anything here by accident.
     */
    public static Set<String> effective(Collection<?> claimed) {
        Set<String> roles = new LinkedHashSet<>();
        if (claimed == null) {
            return roles;
        }
        for (Object value : claimed) {
            if (value == null) {
                continue;
            }
            String role = value.toString().trim().toUpperCase(Locale.ROOT);
            if (KNOWN.contains(role)) {
                roles.add(role);
            }
        }
        if (roles.contains(ADMIN)) {
            roles.add(AGENT);
        }
        return roles;
    }
}
