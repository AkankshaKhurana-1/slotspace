package dev.slotspace.service;

import dev.slotspace.domain.Booking;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.dto.response.OwnerWarehouseRow;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.repository.WarehouseZoneRepository;
import dev.slotspace.repository.report.OwnerReportDao;
import dev.slotspace.service.payment.PaymentMode;
import dev.slotspace.support.Money;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/**
 * The figures behind an owner's dashboard. Everything here is counted from
 * bookings and zones as they stand; nothing is cached or hardcoded.
 */
@Service
public class OwnerDashboardService {

    private final WarehouseRepository warehouses;
    private final WarehouseZoneRepository zones;
    private final BookingRepository bookings;
    private final OwnerReportDao reports;
    private final PaymentMode mode;

    public OwnerDashboardService(WarehouseRepository warehouses, WarehouseZoneRepository zones,
                                 BookingRepository bookings, OwnerReportDao reports, PaymentMode mode) {
        this.warehouses = warehouses;
        this.zones = zones;
        this.bookings = bookings;
        this.reports = reports;
        this.mode = mode;
    }

    public record Summary(
            List<OwnerWarehouseRow> warehouses,
            int totalWarehouses,
            int liveWarehouses,
            int totalZones,
            int heldZonesToday,
            BigDecimal areaOffered,
            BigDecimal areaHeldToday,
            long pendingRequests,
            long confirmedBookings,
            /** What customers paid, less what went back. */
            BigDecimal kept,
            boolean testMoney,
            int occupancyPct) {
        public String money() {
            return Money.format(kept);
        }
    }

    @Transactional(readOnly = true)
    public Summary summary(Long ownerId) {
        List<Warehouse> mine = warehouses.findByOwnerIdOrderByCreatedAtDesc(ownerId);
        LocalDate today = LocalDate.now();

        List<OwnerWarehouseRow> rows = new ArrayList<>();
        int totalZones = 0, totalActive = 0, totalHeld = 0, live = 0;

        BigDecimal areaOffered = BigDecimal.ZERO, areaHeld = BigDecimal.ZERO;
        for (Warehouse w : mine) {
            List<WarehouseZone> zs = zones.findByWarehouseIdOrderByCodeAsc(w.getId());
            List<Long> ids = zs.stream().map(WarehouseZone::getId).toList();

            Set<Long> heldNow = new HashSet<>();
            if (!ids.isEmpty()) {
                for (Booking b : bookings.findConflictingForZones(
                        ids, today, today, BookingStatus.HOLDING_STATUSES)) {
                    if (b.getZone().getStatus() == ZoneStatus.ACTIVE) {
                        heldNow.add(b.getZone().getId());
                    }
                }
            }
            int active = (int) zs.stream().filter(z -> z.getStatus() == ZoneStatus.ACTIVE).count();

            rows.add(new OwnerWarehouseRow(
                    w.getId(), w.getSlug(), w.getName(), w.getCity(),
                    w.getStatus().name(), w.getStatus().label(),
                    zs.size(), active, heldNow.size(), w.getUsableAreaSqft(),
                    zs.stream().map(WarehouseZone::getPricePerSqftMonth)
                      .filter(Objects::nonNull).min(BigDecimal::compareTo).orElse(null)));

            totalZones += zs.size();
            if (w.getStatus() == WarehouseStatus.VERIFIED) {
                live++;
                totalActive += active;
                totalHeld += heldNow.size();
                for (WarehouseZone z : zs) {
                    if (z.getStatus() == ZoneStatus.ACTIVE) {
                        areaOffered = areaOffered.add(z.getUsableAreaSqft());
                        if (heldNow.contains(z.getId())) {
                            areaHeld = areaHeld.add(z.getUsableAreaSqft());
                        }
                    }
                }
            }
        }

        long pending = bookings.countByWarehouseOwnerIdAndStatus(ownerId, BookingStatus.REQUESTED);

        int occupancy = totalActive == 0 ? 0 : Math.round(totalHeld * 100f / totalActive);

        return new Summary(rows, mine.size(), live, totalZones, totalHeld, areaOffered, areaHeld, pending,
                bookings.countByWarehouseOwnerIdAndStatus(ownerId, BookingStatus.CONFIRMED),
                reports.keptEver(ownerId, mode.isTest()), mode.isTest(), occupancy);
    }
}
