package dev.slotspace.service;

import dev.slotspace.domain.SavedWarehouse;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.repository.SavedWarehouseRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.support.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** The customer's saved warehouses. */
@Service
public class SavedWarehouseService {

    private final SavedWarehouseRepository saved;
    private final WarehouseRepository warehouses;

    public SavedWarehouseService(SavedWarehouseRepository saved, WarehouseRepository warehouses) {
        this.saved = saved;
        this.warehouses = warehouses;
    }

    /** @return true when the warehouse is saved after the call */
    @Transactional
    public boolean toggle(Long customerId, Long warehouseId) {
        if (saved.existsByCustomerIdAndWarehouseId(customerId, warehouseId)) {
            saved.deleteByCustomerIdAndWarehouseId(customerId, warehouseId);
            return false;
        }
        if (warehouses.findById(warehouseId).filter(Warehouse::isVerified).isEmpty()) {
            throw new NotFoundException("Warehouse", warehouseId);
        }
        SavedWarehouse row = new SavedWarehouse();
        row.setCustomerId(customerId);
        row.setWarehouseId(warehouseId);
        saved.save(row);
        return true;
    }

    @Transactional(readOnly = true)
    public List<Warehouse> list(Long customerId) {
        List<Long> ids = saved.findWarehouseIds(customerId);
        return ids.isEmpty() ? List.of() : warehouses.findAllById(ids);
    }

    @Transactional(readOnly = true)
    public boolean isSaved(Long customerId, Long warehouseId) {
        return saved.existsByCustomerIdAndWarehouseId(customerId, warehouseId);
    }

    @Transactional(readOnly = true)
    public long count(Long customerId) {
        return saved.countByCustomerId(customerId);
    }
}
