package dev.slotspace.repository;

import dev.slotspace.domain.WarehouseMedia;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface WarehouseMediaRepository extends JpaRepository<WarehouseMedia, Long> {
    List<WarehouseMedia> findByWarehouseIdOrderBySortOrderAsc(Long warehouseId);

    /** Same bytes uploaded on another listing: flagged for human review, never auto-rejected. */
    List<WarehouseMedia> findByContentHash(String contentHash);
}
