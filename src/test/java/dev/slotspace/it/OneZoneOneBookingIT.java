package dev.slotspace.it;

import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.service.AvailabilityService;
import dev.slotspace.support.ValidationException;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The promise the platform rests on: a zone is never held twice for the same day. */
class OneZoneOneBookingIT extends WithDatabase {

    @Autowired AvailabilityService availability;

    @Test
    void tenAcceptedAtOnceLeavesOneHolder() throws Exception {
        WarehouseZone z = zone(owner, "Contested", "Pune");
        List<Callable<Object>> all = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Long id = ask(customer, z, 10 + i % 3, 20 + i);   // every one overlaps every other
            all.add(() -> bookings.approve(id, owner.getId(), null));
        }
        assertThat(together(all)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT count(*) FROM bookings WHERE status = 'OWNER_APPROVED'", Integer.class)).isEqualTo(1);
    }

    @RepeatedTest(5)
    void closingTheDatesAndAcceptingCannotBothHappen() throws Exception {
        WarehouseZone z = zone(owner, "Closing", "Pune");
        Long w = db.queryForObject("SELECT warehouse_id FROM warehouse_zones WHERE id = ?", Long.class, z.getId());
        Long id = ask(customer, z, 10, 20);
        together(List.of(() -> bookings.approve(id, owner.getId(), null),
                () -> availability.close(w, owner.getId(), z.getId(), TODAY.plusDays(15), TODAY.plusDays(16), null)));
        boolean held = "OWNER_APPROVED".equals(state(id));
        int closed = db.queryForObject("SELECT count(*) FROM zone_blackouts", Integer.class);
        assertThat(held && closed > 0).isFalse();
        assertThat(held || closed > 0).isTrue();
    }

    @Test
    void theDatabaseItselfRefusesAnOverlap() {
        WarehouseZone z = zone(owner, "Constraint", "Pune");
        Long a = ask(customer, z, 10, 20);
        Long b = ask(customer, z, 20, 30);   // shares one day
        Long c = ask(customer, z, 21, 30);
        db.update("UPDATE bookings SET status = 'CONFIRMED' WHERE id = ?", a);
        assertThatThrownBy(() -> db.update("UPDATE bookings SET status = 'CONFIRMED' WHERE id = ?", b))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("excl_zone_overlap");
        assertThat(db.update("UPDATE bookings SET status = 'CONFIRMED' WHERE id = ?", c)).isEqualTo(1);
    }

    @Test
    void cancellingFreesTheDates() {
        WarehouseZone z = zone(owner, "Freed", "Pune");
        Long a = ask(customer, z, 10, 20);
        bookings.approve(a, owner.getId(), null);
        assertThatThrownBy(() -> ask(customer, z, 12, 14)).isInstanceOf(ValidationException.class);
        bookings.cancel(a, customer.getId(), "No longer needed");
        assertThat(state(ask(customer, z, 12, 14))).isEqualTo("REQUESTED");
    }

    /** Starts them on the same signal and counts how many succeeded. Refusals must be ones a person can read. */
    private static int together(List<Callable<Object>> all) throws Exception {
        CyclicBarrier start = new CyclicBarrier(all.size());
        try (ExecutorService pool = Executors.newFixedThreadPool(all.size())) {
            List<Future<Boolean>> results = new ArrayList<>();
            for (Callable<Object> one : all) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        one.call();
                        return true;
                    } catch (ValidationException e) {
                        return false;
                    }
                }));
            }
            int won = 0;
            for (Future<Boolean> r : results) {
                won += r.get() ? 1 : 0;
            }
            return won;
        }
    }
}
