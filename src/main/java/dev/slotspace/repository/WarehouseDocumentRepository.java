package dev.slotspace.repository;

import dev.slotspace.domain.WarehouseDocument;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface WarehouseDocumentRepository extends JpaRepository<WarehouseDocument, Long> {
    List<WarehouseDocument> findByWarehouseId(Long warehouseId);
}
