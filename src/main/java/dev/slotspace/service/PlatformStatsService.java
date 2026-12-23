package dev.slotspace.service;

import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.dto.response.PlatformStats;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.WarehouseRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlatformStatsService {

    private final WarehouseRepository warehouses;
    private final JdbcTemplate jdbc;
    private final BookingRepository bookings;

    public PlatformStatsService(WarehouseRepository warehouses,
                                JdbcTemplate jdbc,
                                BookingRepository bookings) {
        this.warehouses = warehouses;
        this.jdbc = jdbc;
        this.bookings = bookings;
    }

    @Transactional(readOnly = true)
    public PlatformStats snapshot() {
        return jdbc.queryForObject("""
                SELECT count(*) AS listed, coalesce(sum(usable_area_sqft), 0) AS area,
                       (SELECT count(*) FROM warehouse_zones z JOIN warehouses w ON w.id = z.warehouse_id
                         WHERE w.status = 'VERIFIED' AND z.status = 'ACTIVE') AS zones
                  FROM warehouses WHERE status = 'VERIFIED'""", (rs, i) -> new PlatformStats(
                rs.getInt("listed"), rs.getLong("zones"), rs.getBigDecimal("area"),
                warehouses.findListedCities().size(),
                bookings.countByStatus(BookingStatus.COMPLETED)));
    }
}
