package dev.slotspace.repository;

import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.enums.WarehouseStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface WarehouseRepository
        extends JpaRepository<Warehouse, Long>, JpaSpecificationExecutor<Warehouse> {

    Optional<Warehouse> findBySlug(String slug);

    boolean existsBySlug(String slug);

    List<Warehouse> findByOwnerIdOrderByCreatedAtDesc(Long ownerId);

    Page<Warehouse> findByStatus(WarehouseStatus status, Pageable pageable);

    long countByStatus(WarehouseStatus status);

    long countByOwnerId(Long ownerId);

    @Query("""
           select w from Warehouse w
             left join fetch w.media
           where w.id = :id
           """)
    Optional<Warehouse> findWithMedia(@Param("id") Long id);

    @Query("select distinct w.city from Warehouse w where w.status = 'VERIFIED' order by w.city")
    List<String> findListedCities();

    @Query("""
           select w.city as city, count(w) as total
           from Warehouse w
           where w.status = 'VERIFIED'
           group by w.city
           order by count(w) desc
           """)
    List<Object[]> countVerifiedByCity();
}
