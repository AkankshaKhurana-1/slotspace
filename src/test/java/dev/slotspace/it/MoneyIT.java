package dev.slotspace.it;

import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.service.PlatformSettings;
import dev.slotspace.service.PlatformSettings.Name;
import dev.slotspace.service.payment.PayoutService;
import dev.slotspace.support.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Commission, the terms a booking keeps, and what an owner is due. Payments here are test ones, as in development. */
class MoneyIT extends WithDatabase {

    @Autowired PlatformSettings settings;
    @Autowired PayoutService payouts;

    private WarehouseZone z;

    @BeforeEach
    void aZone() {
        z = zone(owner, "Money", "Pune");
        signIn(admin);
    }

    private void set(String commission, String freeHours) {
        Map<Name, String> all = new EnumMap<>(Name.class);
        settings.all().forEach(s -> all.put(s.name(), s.value()));
        all.put(Name.COMMISSION_PERCENT, commission);
        all.put(Name.FREE_CANCEL_HOURS, freeHours);
        settings.save(all, admin.getId());
    }

    @Test
    void aBookingKeepsTheTermsItWasMadeUnder() {
        set("8", "24");
        Long id = ask(customer, z, 5, 9);
        set("12", "72");
        bookings.approve(id, owner.getId(), null);   // the rate is the one in force when it is accepted
        set("0", "0");
        assertThat(db.queryForMap("SELECT free_cancel_hours, commission_percent FROM bookings WHERE id = ?", id))
                .containsEntry("free_cancel_hours", 24).containsEntry("commission_percent", new BigDecimal("12.00"));
    }

    @Test
    void aShareIsDueOnlyAfterTheStayAndTheTimeForDisputes() {
        earned("CONFIRMED", 2, 5, "1000", "10");
        assertThat(balance()).containsExactly("0.00", "900.00");
        db.update("UPDATE bookings SET status = 'COMPLETED', start_date = ?, end_date = ?", TODAY.minusDays(20), TODAY.minusDays(10));
        assertThat(balance()).containsExactly("0.00", "900.00");
        db.update("UPDATE bookings SET start_date = ?, end_date = ?", TODAY.minusDays(50), TODAY.minusDays(40));
        assertThat(balance()).containsExactly("900.00", "0.00");
        db.update("INSERT INTO disputes (booking_id, raised_by, dispute_type, description) SELECT id, customer_id, 'OTHER', 'x' FROM bookings");
        assertThat(balance()).containsExactly("0.00", "900.00");
    }

    @Test
    void commissionIsTakenOnWhatWasKept() {
        Long payment = earned("COMPLETED", -50, -40, "1000", "10");
        db.update("INSERT INTO refunds (payment_id, amount, status, cause) VALUES (?, 400, 'PROCESSED', 'DISPUTE')", payment);
        assertThat(balance()).containsExactly("540.00", "0.00");
    }

    @Test
    void testMoneyIsNeverPaidOut() {
        earned("COMPLETED", -50, -40, "1000", "0");
        assertThatThrownBy(() -> payouts.record(owner.getId(), BigDecimal.TEN, TODAY, "UTR-1234", null, admin.getId()))
                .isInstanceOf(ValidationException.class);
        assertThat(db.queryForObject("SELECT count(*) FROM owner_payouts", Integer.class)).isZero();
    }

    private String[] balance() {
        var b = payouts.statement(owner.getId()).balance();
        return new String[] {b.due().setScale(2).toPlainString(), b.held().setScale(2).toPlainString()};
    }

    private Long earned(String status, int from, int to, String amount, String percent) {
        Long id = db.queryForObject("INSERT INTO bookings (reference, customer_id, warehouse_id, zone_id, start_date, end_date, area_sqft, "
                + "status, price_total, commission_percent) VALUES ('T-1', ?, (SELECT warehouse_id FROM warehouse_zones WHERE id = ?), ?, ?, ?, 10, ?, "
                + "?::numeric, ?::numeric) RETURNING id", Long.class, customer.getId(), z.getId(), z.getId(), TODAY.plusDays(from),
                TODAY.plusDays(to), status, amount, percent);
        return db.queryForObject("INSERT INTO payments (booking_id, provider_order_id, provider_payment_id, amount, status, test_mode, paid_at) "
                + "VALUES (?, 'o1', 'p1', ?::numeric, 'PAID', true, now()) RETURNING id", Long.class, id, amount);
    }
}
