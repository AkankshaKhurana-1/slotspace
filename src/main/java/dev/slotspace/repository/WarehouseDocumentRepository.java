package dev.slotspace.repository;

import dev.slotspace.domain.WarehouseDocument;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface WarehouseDocumentRepository extends JpaRepository<WarehouseDocument, Long> {

    List<WarehouseDocument> findByWarehouseIdOrderByIdAsc(Long warehouseId);

    long countByWarehouseId(Long warehouseId);

    /** The same paper used for someone else's building. An owner reusing their own is normal. */
    @Query("""
           select distinct d.warehouse.name from WarehouseDocument d
           where d.contentHash in :hashes and d.warehouse.owner.id <> :ownerId order by d.warehouse.name
           """)
    List<String> findOtherOwnersListingsWith(@Param("hashes") Collection<String> hashes,
                                             @Param("ownerId") Long ownerId);
}
