package com.trippulse.security;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RolesTest {

    @Test
    void adminImpliesAgent() {
        assertThat(Roles.effective(List.of("ADMIN"))).containsExactlyInAnyOrder("ADMIN", "AGENT");
    }

    @Test
    void agentIsJustAgent() {
        assertThat(Roles.effective(List.of("AGENT"))).containsExactly("AGENT");
    }

    @Test
    void unknownRolesAreDroppedAndCaseIsIgnored() {
        assertThat(Roles.effective(List.of("agent", " Superuser ", "ROOT"))).containsExactly("AGENT");
    }

    @Test
    void missingOrNullClaimsGrantNothing() {
        assertThat(Roles.effective(null)).isEmpty();
        assertThat(Roles.effective(Arrays.asList(null, ""))).isEmpty();
    }
}
