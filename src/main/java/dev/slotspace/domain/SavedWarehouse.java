package dev.slotspace.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "saved_warehouses")
@IdClass(SavedWarehouse.Key.class)
public class SavedWarehouse {

    @Id
    @Column(name = "customer_id")
    private Long customerId;

    @Id
    @Column(name = "warehouse_id")
    private Long warehouseId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public SavedWarehouse(Long customerId, Long warehouseId) {
        this.customerId = customerId;
        this.warehouseId = warehouseId;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    public static class Key implements Serializable {
        private Long customerId;
        private Long warehouseId;

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Key key)) return false;
            return Objects.equals(customerId, key.customerId)
                    && Objects.equals(warehouseId, key.warehouseId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(customerId, warehouseId);
        }
    }
}
