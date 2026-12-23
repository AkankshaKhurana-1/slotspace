package dev.slotspace.it;

import dev.slotspace.domain.User;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.UserStatus;
import dev.slotspace.dto.request.WarehouseForm;
import dev.slotspace.dto.request.ZoneForm;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.Attempts;
import dev.slotspace.service.OwnerWarehouseService;
import dev.slotspace.service.allocation.AllocationRequest;
import dev.slotspace.service.booking.BookingService;
import dev.slotspace.service.payment.PaymentGateway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

/**
 * The whole application against a real PostgreSQL. Its schema is dropped and
 * built again from the migrations, so it only ever touches a database whose name
 * ends in _test. The payment provider is the one thing that is pretended.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(WithDatabase.FreshSchema.class)
abstract class WithDatabase {

    @TestConfiguration
    static class FreshSchema {
        @Bean
        FlywayMigrationStrategy fromNothing() {
            return flyway -> {
                try (Connection c = flyway.getConfiguration().getDataSource().getConnection()) {
                    if (!c.getCatalog().endsWith("_test")) {
                        throw new IllegalStateException("Refusing to empty the database " + c.getCatalog()
                                + ": these tests need one whose name ends in _test.");
                    }
                } catch (java.sql.SQLException e) {
                    throw new IllegalStateException("These tests need PostgreSQL. Set SLOTSPACE_TEST_DB_URL.", e);
                }
                flyway.clean();
                flyway.migrate();
            };
        }
    }

    static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Kolkata"));

    @Autowired MockMvc http;
    @Autowired JdbcTemplate db;
    @Autowired UserRepository users;
    @Autowired OwnerWarehouseService listings;
    @Autowired BookingService bookings;
    @Autowired Attempts attempts;
    @MockitoBean PaymentGateway gateway;

    User admin;
    User owner;
    User customer;

    @BeforeEach
    void startClean() {
        db.execute("TRUNCATE users, audit_logs, platform_settings RESTART IDENTITY CASCADE");
        SecurityContextHolder.clearContext();
        admin = person(Role.ADMIN, "admin");
        owner = person(Role.OWNER, "owner");
        customer = person(Role.CUSTOMER, "customer");
    }

    User person(Role role, String name) {
        User u = new User();
        u.setEmail(name + "@example.test");
        u.setFullName(name);
        u.setRole(role);
        u.setStatus(UserStatus.ACTIVE);
        u.setPasswordHash("{never matches}");
        return users.save(u);
    }

    /** A live listing with one zone of 400 sq ft at 20 rupees, bookable by the day. */
    WarehouseZone zone(User by, String warehouse, String city) {
        Warehouse w = listings.create(warehouseForm(warehouse, city), by.getId());
        WarehouseZone z = listings.saveZone(w.getId(), zoneForm("A1", "400", "20"), by.getId());
        db.update("UPDATE warehouses SET status = 'VERIFIED', verified_at = now() WHERE id = ?", w.getId());
        return z;
    }

    static WarehouseForm warehouseForm(String name, String city) {
        WarehouseForm f = new WarehouseForm();
        f.setName(name);
        f.setAddressLine1("Plot 7, private lane");
        f.setCity(city);
        f.setState("Punjab");
        f.setPincode("141010");
        f.setLatitude(new BigDecimal("30.9"));
        f.setLongitude(new BigDecimal("75.85"));
        f.setTotalAreaSqft(new BigDecimal("5000"));
        f.setUsableAreaSqft(new BigDecimal("4000"));
        return f;
    }

    static ZoneForm zoneForm(String code, String area, String price) {
        ZoneForm f = new ZoneForm();
        f.setCode(code);
        f.setName("Zone " + code);
        f.setLengthFt(new BigDecimal("40"));
        f.setWidthFt(new BigDecimal("30"));
        f.setHeightFt(new BigDecimal("16"));
        f.setUsableAreaSqft(new BigDecimal(area));
        f.setPricePerSqftMonth(new BigDecimal(price));
        f.setMinBookingDays(1);
        return f;
    }

    static AllocationRequest stay(int area, int from, int to) {
        return AllocationRequest.of(BigDecimal.valueOf(area), TODAY.plusDays(from), TODAY.plusDays(to));
    }

    Long ask(User who, WarehouseZone z, int from, int to) {
        return bookings.request(who.getId(), z.getId(), stay(100, from, to), "Cartons").getId();
    }

    String state(Long bookingId) {
        return db.queryForObject("SELECT status FROM bookings WHERE id = ?", String.class, bookingId);
    }

    static RequestPostProcessor as(User u) {
        return user(new AppUser(u));
    }

    static MockHttpServletRequestBuilder get(String path, Object... vars) {
        return MockMvcRequestBuilders.get(path, vars);
    }

    static MockHttpServletRequestBuilder post(String path, Object... vars) {
        return MockMvcRequestBuilders.post(path, vars).with(csrf());
    }

    /** For calling a service that asks who is signed in. */
    static void signIn(User u) {
        AppUser me = new AppUser(u);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(me, null, me.getAuthorities()));
    }
}
