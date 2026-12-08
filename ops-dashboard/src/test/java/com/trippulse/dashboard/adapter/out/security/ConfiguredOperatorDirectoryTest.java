package com.trippulse.dashboard.adapter.out.security;

import com.trippulse.dashboard.adapter.out.security.ConfiguredOperatorDirectory.Entry;
import com.trippulse.dashboard.application.port.out.OperatorDirectory.Account;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConfiguredOperatorDirectoryTest {

    static final int FAST = 4;   // lowest BCrypt cost: these tests are about behaviour, not cost

    @Test
    void passwordsAreHashedAndChecked() {
        ConfiguredOperatorDirectory directory = new ConfiguredOperatorDirectory(
                List.of(new Entry("Agent", "Demo Agent", "agent-pass-1", List.of("AGENT"))), FAST);

        Account account = directory.find("AGENT ").orElseThrow();

        assertThat(account.passwordHash()).startsWith("$2").doesNotContain("agent-pass-1");
        assertThat(directory.passwordMatches(account, "agent-pass-1")).isTrue();
        assertThat(directory.passwordMatches(account, "agent-pass-2")).isFalse();
        assertThat(account.operator().username()).isEqualTo("agent");
        directory.simulatePasswordCheck("anything");
    }

    @Test
    void anAccountWithoutAPasswordIsNotCreated() {
        ConfiguredOperatorDirectory directory = new ConfiguredOperatorDirectory(
                List.of(new Entry("admin", "Demo Admin", "", List.of("ADMIN")),
                        new Entry("agent", "Demo Agent", null, List.of("AGENT"))), FAST);

        assertThat(directory.find("admin")).isEmpty();
        assertThat(directory.find("agent")).isEmpty();
        assertThat(directory.find(null)).isEmpty();
    }

    @Test
    void shortPasswordsDuplicatesAndUnknownRolesAreConfigurationErrors() {
        assertThatThrownBy(() -> new ConfiguredOperatorDirectory(
                List.of(new Entry("agent", null, "short", List.of("AGENT"))), FAST))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("shorter");
        assertThatThrownBy(() -> new ConfiguredOperatorDirectory(
                List.of(new Entry("agent", null, "long-enough-1", List.of("AGENT")),
                        new Entry("AGENT", null, "long-enough-2", List.of("AGENT"))), FAST))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("twice");
        assertThatThrownBy(() -> new ConfiguredOperatorDirectory(
                List.of(new Entry("agent", null, "long-enough-1", List.of("SUPERUSER"))), FAST))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no known role");
    }

    @Test
    void theEntryNeverPrintsItsPassword() {
        assertThat(new Entry("agent", null, "secret-pass", List.of("AGENT")).toString()).doesNotContain("secret-pass");
    }
}
