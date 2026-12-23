package dev.slotspace.service;

import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.dto.response.PlatformStats;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.repository.WarehouseZoneRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

@Service
public class PlatformStatsService {

    private final WarehouseRepository warehouses;
    private final WarehouseZoneRepository zones;
    private final BookingRepository bookings;

    public PlatformStatsService(WarehouseRepository warehouses,
                                WarehouseZoneRepository zones,
                                BookingRepository bookings) {
        this.warehouses = warehouses;
        this.zones = zones;
        this.bookings = bookings;
    }

    @Transactional(readOnly = true)
    public PlatformStats snapshot() {
        List<Warehouse> verified = warehouses.findByStatus(
                WarehouseStatus.VERIFIED,
                org.springframework.data.domain.Pageable.unpaged()).getContent();

        long zoneCount = 0;
        BigDecimal area = BigDecimal.ZERO;
        for (Warehouse w : verified) {
            List<dev.slotspace.domain.WarehouseZone> ws =
                    zones.findByWarehouseIdAndStatus(w.getId(), ZoneStatus.ACTIVE);
            zoneCount += ws.size();
            area = area.add(w.getUsableAreaSqft());
        }

        return new PlatformStats(
                verified.size(),
                zoneCount,
                area,
                warehouses.findListedCities().size(),
                bookings.countByStatus(BookingStatus.COMPLETED));
    }
}
