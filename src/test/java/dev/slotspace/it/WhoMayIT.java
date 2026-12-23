package dev.slotspace.it;

import dev.slotspace.domain.User;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.enums.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Every door is locked on the server, whatever the page shows. */
class WhoMayIT extends WithDatabase {

    @ParameterizedTest
    @CsvSource({
            "/admin,ADMIN", "/admin/users,ADMIN", "/admin/bookings,ADMIN", "/admin/payouts,ADMIN", "/admin/reports,ADMIN",
            "/admin/activity,ADMIN", "/admin/catalogue,ADMIN", "/admin/settings,ADMIN", "/admin/audit,ADMIN", "/admin/refunds,ADMIN",
            "/admin/reviews,ADMIN", "/admin/disputes,ADMIN", "/admin/verification,ADMIN",
            "/owner,OWNER", "/owner/warehouses/new,OWNER", "/owner/earnings,OWNER", "/owner/analytics,OWNER",
            "/dashboard,CUSTOMER", "/saved,CUSTOMER", "/assistant,CUSTOMER"})
    void onlyTheRightRoleOpensIt(String path, Role role) throws Exception {
        for (User u : new User[] {admin, owner, customer}) {
            int got = http.perform(get(path).with(as(u))).andReturn().getResponse().getStatus();
            boolean administratorMaySee = role == Role.CUSTOMER && u.getRole() == Role.ADMIN;
            if (u.getRole() == role) {
                assertThat(got).as("%s as %s", path, u.getRole()).isEqualTo(200);
            } else if (!administratorMaySee) {
                assertThat(got).as("%s as %s", path, u.getRole()).isEqualTo(403);
            }
        }
        http.perform(get(path)).andExpect(redirectedUrlPattern("**/login"));
    }

    @Test
    void aFormWithoutItsTokenIsRefused() throws Exception {
        http.perform(MockMvcRequestBuilders.post("/admin/settings").with(as(admin)).param("COMMISSION_PERCENT", "50"))
                .andExpect(status().isForbidden());
        assertThat(db.queryForObject("SELECT count(*) FROM platform_settings", Integer.class)).isZero();
    }

    @Test
    void someoneElsesBookingIsNotThere() throws Exception {
        WarehouseZone z = zone(owner, "Private", "Pune");
        Long id = ask(customer, z, 5, 9);
        String at = "/bookings/" + db.queryForObject("SELECT reference FROM bookings", String.class);
        User other = person(Role.CUSTOMER, "other");
        User rival = person(Role.OWNER, "rival");
        for (User u : new User[] {other, rival}) {
            assertThat(http.perform(get(at).with(as(u))).andReturn().getResponse().getStatus()).isIn(403, 404);
            http.perform(post("/bookings/{id}/approve", id).with(as(u)));
            http.perform(post("/bookings/{id}/cancel", id).with(as(u)));
        }
        http.perform(post("/bookings/{id}/approve", id).with(as(customer)));   // not theirs to accept
        assertThat(state(id)).isEqualTo("REQUESTED");
        http.perform(get(at).with(as(customer))).andExpect(status().isOk());
        http.perform(get(at).with(as(owner))).andExpect(status().isOk());
    }

    @Test
    void someoneElsesListingCannotBeChanged() throws Exception {
        WarehouseZone z = zone(owner, "Mine", "Pune");
        Long w = db.queryForObject("SELECT id FROM warehouses", Long.class);
        User rival = person(Role.OWNER, "rival");
        for (String path : new String[] {"edit", "zones", "availability"}) {
            http.perform(get("/owner/warehouses/{w}/" + path, w).with(as(rival))).andExpect(status().isNotFound());
        }
        for (String path : new String[] {"pause", "delete", "submit", "zones/" + z.getId() + "/delete"}) {
            http.perform(post("/owner/warehouses/{w}/" + path, w).with(as(rival)));
        }
        assertThat(db.queryForObject("SELECT status FROM warehouses", String.class)).isEqualTo("VERIFIED");
        assertThat(db.queryForObject("SELECT count(*) FROM warehouse_zones", Integer.class)).isEqualTo(1);
    }

    @Test
    void theStreetAddressIsForPeopleWhoHavePaid() throws Exception {
        WarehouseZone z = zone(owner, "Discreet", "Pune");
        String page = "/warehouses/" + db.queryForObject("SELECT slug FROM warehouses", String.class);
        http.perform(get(page)).andExpect(status().isOk()).andExpect(content().string(not(containsString("private lane"))));
        http.perform(get("/api/public" + page)).andExpect(status().isOk()).andExpect(content().string(not(containsString("private lane"))));
        Long id = ask(customer, z, 5, 9);
        http.perform(get(page).with(as(customer))).andExpect(content().string(not(containsString("private lane"))));
        db.update("UPDATE bookings SET status = 'CONFIRMED' WHERE id = ?", id);
        http.perform(get(page).with(as(customer))).andExpect(content().string(containsString("private lane")));
    }

    @Test
    void nobodyRegistersAsAnAdministrator() throws Exception {
        http.perform(post("/register").param("fullName", "Sneaky").param("email", "sneaky@example.test").param("password", "Godown#2027")
                .param("confirmPassword", "Godown#2027").param("role", "ADMIN").param("acceptTerms", "true"));
        assertThat(users.existsByEmailIgnoreCase("sneaky@example.test")).isFalse();
    }
}
