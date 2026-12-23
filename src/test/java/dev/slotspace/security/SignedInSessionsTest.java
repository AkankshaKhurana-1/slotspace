package dev.slotspace.security;

import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.Role;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.session.SessionRegistryImpl;

import static org.assertj.core.api.Assertions.assertThat;

class SignedInSessionsTest {

    @Test
    void oneAccountsSessionsAreFoundTogetherAndNobodyElsesEnded() {
        SessionRegistryImpl registry = new SessionRegistryImpl();
        registry.registerNewSession("laptop", signIn(1L));
        registry.registerNewSession("phone", signIn(1L));
        registry.registerNewSession("stranger", signIn(2L));
        SignedInSessions sessions = new SignedInSessions(registry);

        assertThat(registry.getAllSessions(signIn(1L), false)).as("counted towards one limit").hasSize(2);
        assertThat(sessions.elsewhere(1L, "laptop")).isEqualTo(1);
        assertThat(sessions.signOut(1L, "laptop")).isEqualTo(1);
        assertThat(registry.getSessionInformation("phone").isExpired()).isTrue();
        assertThat(registry.getSessionInformation("laptop").isExpired()).isFalse();
        assertThat(registry.getSessionInformation("stranger").isExpired()).isFalse();
    }

    private static AppUser signIn(Long id) {
        User u = new User();
        u.setId(id);
        u.setRole(Role.CUSTOMER);
        return new AppUser(u);
    }
}
