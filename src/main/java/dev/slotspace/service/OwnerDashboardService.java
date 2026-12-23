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

    public OwnerDashboardService(WarehouseRepository warehouses, WarehouseZoneRepository zones,
                                 BookingRepository bookings) {
        this.warehouses = warehouses;
        this.zones = zones;
        this.bookings = bookings;
    }

    public record Summary(
            List<OwnerWarehouseRow> warehouses,
            int totalWarehouses,
            int liveWarehouses,
            int totalZones,
            int heldZonesToday,
            long pendingRequests,
            BigDecimal confirmedRevenue,
            int occupancyPct) {}

    @Transactional(readOnly = true)
    public Summary summary(Long ownerId) {
        List<Warehouse> mine = warehouses.findByOwnerIdOrderByCreatedAtDesc(ownerId);
        LocalDate today = LocalDate.now();

        List<OwnerWarehouseRow> rows = new ArrayList<>();
        int totalZones = 0, totalActive = 0, totalHeld = 0, live = 0;

        for (Warehouse w : mine) {
            List<WarehouseZone> zs = zones.findByWarehouseIdOrderByCodeAsc(w.getId());
            List<Long> ids = zs.stream().map(WarehouseZone::getId).toList();

            Set<Long> heldNow = new HashSet<>();
            if (!ids.isEmpty()) {
                for (Booking b : bookings.findConflictingForZones(
                        ids, today, today, BookingStatus.HOLDING_STATUSES)) {
                    heldNow.add(b.getZone().getId());
                }
            }
            int active = (int) zs.stream().filter(z -> z.getStatus() == ZoneStatus.ACTIVE).count();

            rows.add(new OwnerWarehouseRow(
                    w.getId(), w.getSlug(), w.getName(), w.getCity(),
                    w.getStatus().name(), label(w.getStatus()),
                    zs.size(), active, heldNow.size(), w.getUsableAreaSqft(),
                    zs.stream().map(WarehouseZone::getPricePerSqftMonth)
                      .filter(Objects::nonNull).min(BigDecimal::compareTo).orElse(null)));

            totalZones += zs.size();
            totalActive += active;
            totalHeld += heldNow.size();
            if (w.getStatus() == WarehouseStatus.VERIFIED) live++;
        }

        long pending = bookings.countByWarehouseOwnerIdAndStatus(ownerId, BookingStatus.REQUESTED);
        BigDecimal revenue = bookings.sumPriceForOwner(ownerId,
                List.of(BookingStatus.CONFIRMED, BookingStatus.COMPLETED));

        int occupancy = totalActive == 0 ? 0 : Math.round(totalHeld * 100f / totalActive);

        return new Summary(rows, mine.size(), live, totalZones, totalHeld, pending,
                revenue == null ? BigDecimal.ZERO : revenue, occupancy);
    }

    private String label(WarehouseStatus s) {
        return switch (s) {
            case DRAFT -> "Draft";
            case PENDING_VERIFICATION -> "Awaiting review";
            case VERIFIED -> "Live";
            case CHANGES_REQUESTED -> "Changes requested";
            case REJECTED -> "Rejected";
            case SUSPENDED -> "Suspended";
            case INACTIVE -> "Inactive";
        };
    }
}
