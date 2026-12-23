package dev.slotspace.repository;

import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.enums.ZoneStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface WarehouseZoneRepository extends JpaRepository<WarehouseZone, Long> {

    List<WarehouseZone> findByWarehouseIdOrderByCodeAsc(Long warehouseId);

    /** Taken by anything that commits a zone's days: a booking being held, or dates being closed. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select z from WarehouseZone z where z.id = :id")
    Optional<WarehouseZone> lockById(@Param("id") Long id);

    List<WarehouseZone> findByWarehouseIdAndStatus(Long warehouseId, ZoneStatus status);

    Optional<WarehouseZone> findByWarehouseIdAndCodeIgnoreCase(Long warehouseId, String code);

    long countByWarehouseId(Long warehouseId);

    @Query("select coalesce(sum(z.usableAreaSqft), 0) from WarehouseZone z where z.warehouse.id = :warehouseId")
    BigDecimal totalZoneArea(@Param("warehouseId") Long warehouseId);

    @Query("""
           select coalesce(sum(z.usableAreaSqft), 0) from WarehouseZone z
           where z.warehouse.id = :warehouseId and z.status = 'ACTIVE'
           """)
    BigDecimal activeZoneArea(@Param("warehouseId") Long warehouseId);

    /** Zones of verified, listable warehouses that are large enough for the request. */
    @Query("""
           select z from WarehouseZone z
             join fetch z.warehouse w
           where w.status = 'VERIFIED'
             and z.status = 'ACTIVE'
             and z.usableAreaSqft >= :minArea
           """)
    List<WarehouseZone> findCandidateZones(@Param("minArea") BigDecimal minArea);

    /** The smallest minimum stay any bookable zone offers, for empty-result help. */
    @Query("""
           select min(z.minBookingDays) from WarehouseZone z
           where z.status = dev.slotspace.domain.enums.ZoneStatus.ACTIVE
             and z.warehouse.status = dev.slotspace.domain.enums.WarehouseStatus.VERIFIED
           """)
    Integer shortestMinBookingDays();
}
