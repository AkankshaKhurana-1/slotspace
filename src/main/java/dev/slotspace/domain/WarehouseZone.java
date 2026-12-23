package dev.slotspace.domain;

import dev.slotspace.domain.enums.AccessPath;
import dev.slotspace.domain.enums.ZoneStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * A physically bounded, separately bookable part of a warehouse floor.
 * Bookings are made against a zone, never against a pool of square feet:
 * remaining area in a warehouse does not imply a usable contiguous space.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "warehouse_zones")
public class WarehouseZone extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "warehouse_id", nullable = false)
    private Warehouse warehouse;

    @Column(nullable = false, length = 32)
    private String code;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(name = "length_ft", nullable = false, precision = 8, scale = 2)
    private BigDecimal lengthFt;

    @Column(name = "width_ft", nullable = false, precision = 8, scale = 2)
    private BigDecimal widthFt;

    @Column(name = "height_ft", precision = 8, scale = 2)
    private BigDecimal heightFt;

    /** Area a customer can actually load, after in-zone aisles and clearances. */
    @Column(name = "usable_area_sqft", nullable = false, precision = 10, scale = 2)
    private BigDecimal usableAreaSqft;

    @Column(name = "pallet_capacity")
    private Integer palletCapacity;

    @Column(name = "floor_level", nullable = false)
    private int floorLevel = 0;

    @Enumerated(EnumType.STRING)
    @Column(name = "access_path", nullable = false, length = 64)
    private AccessPath accessPath = AccessPath.AISLE;

    @Column(name = "price_per_sqft_month", nullable = false, precision = 10, scale = 2)
    private BigDecimal pricePerSqftMonth;

    @Column(name = "min_booking_days", nullable = false)
    private int minBookingDays = 30;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ZoneStatus status = ZoneStatus.ACTIVE;

    /** Of this zone itself. A cooled building can still have ambient halls. */
    @Column(name = "temperature_controlled", nullable = false)
    private boolean temperatureControlled = false;

    @Column(name = "humidity_controlled", nullable = false)
    private boolean humidityControlled = false;

    @Column(name = "layout_x", nullable = false, precision = 8, scale = 2)
    private BigDecimal layoutX = BigDecimal.ZERO;

    @Column(name = "layout_y", nullable = false, precision = 8, scale = 2)
    private BigDecimal layoutY = BigDecimal.ZERO;

    @Column(name = "layout_rotation", nullable = false, precision = 6, scale = 2)
    private BigDecimal layoutRotation = BigDecimal.ZERO;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "zone_goods",
            joinColumns = @JoinColumn(name = "zone_id"),
            inverseJoinColumns = @JoinColumn(name = "goods_category_id"))
    private Set<GoodsCategory> allowedGoods = new LinkedHashSet<>();

    public BigDecimal footprintSqft() {
        return lengthFt.multiply(widthFt).setScale(2, RoundingMode.HALF_UP);
    }

    public boolean isBookable() {
        return status == ZoneStatus.ACTIVE;
    }

    /** Monthly price for the whole zone at its usable area. */
    public BigDecimal monthlyPrice() {
        return pricePerSqftMonth.multiply(usableAreaSqft).setScale(2, RoundingMode.HALF_UP);
    }
}
