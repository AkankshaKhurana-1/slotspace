package dev.slotspace.repository;

import dev.slotspace.domain.ZoneBlackout;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface ZoneBlackoutRepository extends JpaRepository<ZoneBlackout, Long> {

    List<ZoneBlackout> findByZoneIdOrderByStartDateAsc(Long zoneId);

    @Query("""
           select b from ZoneBlackout b
           where b.zone.id = :zoneId
             and b.startDate <= :end
             and b.endDate >= :start
           """)
    List<ZoneBlackout> findOverlapping(@Param("zoneId") Long zoneId,
                                       @Param("start") LocalDate start,
                                       @Param("end") LocalDate end);

    @Query("""
           select b from ZoneBlackout b
           where b.zone.id in :zoneIds
             and b.startDate <= :end
             and b.endDate >= :start
           """)
    List<ZoneBlackout> findOverlappingForZones(@Param("zoneIds") List<Long> zoneIds,
                                               @Param("start") LocalDate start,
                                               @Param("end") LocalDate end);

    /** Not over yet, soonest first. */
    @Query("""
           select b from ZoneBlackout b join fetch b.zone z
           where z.warehouse.id = :warehouseId and b.endDate >= :today
           order by b.startDate, z.code, b.id
           """)
    List<ZoneBlackout> findCurrent(@Param("warehouseId") Long warehouseId, @Param("today") LocalDate today);
}
