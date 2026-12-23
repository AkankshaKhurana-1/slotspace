package dev.slotspace.repository;

import dev.slotspace.domain.WarehouseMedia;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface WarehouseMediaRepository extends JpaRepository<WarehouseMedia, Long> {

    long countByWarehouseId(Long warehouseId);

    /** Everything, for the owner and administrators. Main photo first. */
    @Query("select m from WarehouseMedia m where m.warehouse.id = :id order by m.primaryImage desc, m.sortOrder, m.id")
    List<WarehouseMedia> findAllFor(@Param("id") Long warehouseId);

    /** Only what customers may see. */
    @Query("""
           select m from WarehouseMedia m where m.warehouse.id = :id and m.approved = true
           order by m.primaryImage desc, m.sortOrder, m.id
           """)
    List<WarehouseMedia> findPublicFor(@Param("id") Long warehouseId);

    @Query("select m from WarehouseMedia m join fetch m.warehouse w join fetch w.owner where m.storageKey = :key")
    Optional<WarehouseMedia> findByStorageKey(@Param("key") String key);

    /** Listings carrying the very same file: a question for a person, never a refusal. */
    @Query("""
           select distinct m.warehouse.name from WarehouseMedia m
           where m.contentHash in :hashes and m.warehouse.id <> :id order by m.warehouse.name
           """)
    List<String> findOtherListingsWith(@Param("hashes") Collection<String> hashes, @Param("id") Long warehouseId);
}
