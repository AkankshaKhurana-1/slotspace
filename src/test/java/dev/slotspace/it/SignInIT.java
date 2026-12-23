package dev.slotspace.it;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;

/** Signing in, being slowed down, and being suspended. */
class SignInIT extends WithDatabase {

    private String tryIt(String email, String password, String from) throws Exception {
        return http.perform(post("/login").param("email", email).param("password", password)
                .with(r -> { r.setRemoteAddr(from); return r; })).andReturn().getResponse().getRedirectedUrl();
    }

    private void giveEveryoneAPassword() {
        db.update("UPDATE users SET password_hash = ?", new BCryptPasswordEncoder(4).encode("Godown#2027"));
    }

    @Test
    void eachRoleLandsOnItsOwnDashboard() throws Exception {
        giveEveryoneAPassword();
        assertThat(tryIt("admin@example.test", "Godown#2027", "10.1.0.1")).isEqualTo("/admin");
        assertThat(tryIt("OWNER@example.test", "Godown#2027", "10.1.0.1")).isEqualTo("/owner");
        assertThat(tryIt("customer@example.test", "Godown#2027", "10.1.0.1")).isEqualTo("/dashboard");
    }

    @Test
    void wrongPasswordsAreSlowedDownAndWrittenDownOnce() throws Exception {
        giveEveryoneAPassword();
        for (int i = 0; i < 5; i++) {
            assertThat(tryIt("customer@example.test", "wrong", "10.2.0.1")).isEqualTo("/login?error");
        }
        for (int i = 0; i < 3; i++) {
            assertThat(tryIt("customer@example.test", "Godown#2027", "10.2.0.1")).startsWith("/login?wait=");
        }
        assertThat(tryIt("customer@example.test", "Godown#2027", "10.2.0.2")).isEqualTo("/dashboard");
        assertThat(db.queryForObject("SELECT count(*) FROM audit_logs WHERE action = 'LOGIN_BLOCKED'", Integer.class)).isEqualTo(1);
    }

    @Test
    void aSuspendedAccountCannotSignInAndAStrangerIsNotTold() throws Exception {
        giveEveryoneAPassword();
        db.update("UPDATE users SET status = 'SUSPENDED', status_note = 'Unpaid bookings' WHERE id = ?", customer.getId());
        MockHttpSession mine = new MockHttpSession();
        http.perform(post("/login").session(mine).param("email", "customer@example.test").param("password", "Godown#2027")
                .with(r -> { r.setRemoteAddr("10.3.0.1"); return r; }));
        assertThat(http.perform(get("/login").param("error", "").session(mine)).andReturn().getResponse().getContentAsString()).contains("Unpaid bookings");
        for (int i = 0; i < 8; i++) {
            assertThat(tryIt("customer@example.test", "Godown#2027", "10.3.0.1")).isEqualTo("/login?error");
        }
        db.update("UPDATE users SET status = 'ACTIVE' WHERE id = ?", customer.getId());
        assertThat(tryIt("customer@example.test", "Godown#2027", "10.3.0.1")).isEqualTo("/dashboard");
        db.update("UPDATE users SET status = 'SUSPENDED' WHERE id = ?", customer.getId());
        MockHttpSession stranger = new MockHttpSession();
        http.perform(post("/login").session(stranger).param("email", "customer@example.test").param("password", "guess")
                .with(r -> { r.setRemoteAddr("10.3.0.2"); return r; }));
        assertThat(http.perform(get("/login").param("error", "").session(stranger)).andReturn().getResponse().getContentAsString()).doesNotContain("Unpaid bookings");
    }
}
