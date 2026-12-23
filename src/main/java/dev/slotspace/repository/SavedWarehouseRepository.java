package dev.slotspace.repository;

import dev.slotspace.domain.SavedWarehouse;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface SavedWarehouseRepository
        extends JpaRepository<SavedWarehouse, SavedWarehouse.Key> {

    List<SavedWarehouse> findByCustomerId(Long customerId);

    boolean existsByCustomerIdAndWarehouseId(Long customerId, Long warehouseId);

    void deleteByCustomerIdAndWarehouseId(Long customerId, Long warehouseId);

    @Query("select s.warehouseId from SavedWarehouse s where s.customerId = :customerId")
    List<Long> findWarehouseIds(@Param("customerId") Long customerId);

    long countByCustomerId(Long customerId);
}
