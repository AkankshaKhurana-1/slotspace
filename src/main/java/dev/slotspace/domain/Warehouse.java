package dev.slotspace.domain;

import dev.slotspace.domain.enums.LocationPrecision;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.domain.enums.WarehouseType;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "warehouses")
public class Warehouse extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private User owner;

    @NotBlank
    @Column(nullable = false, length = 190)
    private String name;

    @Column(nullable = false, unique = true, length = 220)
    private String slug;

    @Column(columnDefinition = "text")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "warehouse_type", nullable = false, length = 48)
    private WarehouseType warehouseType = WarehouseType.GENERAL;

    @NotBlank
    @Column(name = "address_line1", nullable = false)
    private String addressLine1;

    @Column(name = "address_line2")
    private String addressLine2;

    @Column(length = 128)
    private String locality;

    @NotBlank
    @Column(nullable = false, length = 128)
    private String city;

    @NotBlank
    @Column(nullable = false, length = 128)
    private String state;

    @NotBlank
    @Column(nullable = false, length = 16)
    private String pincode;

    @Column(nullable = false, length = 64)
    private String country = "India";

    @Column(precision = 10, scale = 7)
    private BigDecimal latitude;

    @Column(precision = 10, scale = 7)
    private BigDecimal longitude;

    @Enumerated(EnumType.STRING)
    @Column(name = "location_precision", nullable = false, length = 24)
    private LocationPrecision locationPrecision = LocationPrecision.APPROXIMATE;

    @Column(name = "total_area_sqft", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAreaSqft;

    /** Floor area excluding permanent aisles, offices and unusable structure. */
    @Column(name = "usable_area_sqft", nullable = false, precision = 12, scale = 2)
    private BigDecimal usableAreaSqft;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private WarehouseStatus status = WarehouseStatus.DRAFT;

    /** Taken down only because the owner's account was suspended. */
    @Column(name = "suspended_with_owner", nullable = false)
    private boolean suspendedWithOwner = false;

    /** Was live and the owner took it off sale. It can go straight back. */
    @Column(name = "paused_by_owner", nullable = false)
    private boolean pausedByOwner = false;

    @Column(name = "verification_notes", columnDefinition = "text")
    private String verificationNotes;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "verified_by")
    private User verifiedBy;

    @Column(name = "rating_average", nullable = false, precision = 3, scale = 2)
    private BigDecimal ratingAverage = BigDecimal.ZERO;

    @Column(name = "rating_count", nullable = false)
    private int ratingCount = 0;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "warehouse_facilities",
            joinColumns = @JoinColumn(name = "warehouse_id"),
            inverseJoinColumns = @JoinColumn(name = "facility_id"))
    private Set<Facility> facilities = new LinkedHashSet<>();

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "warehouse_goods",
            joinColumns = @JoinColumn(name = "warehouse_id"),
            inverseJoinColumns = @JoinColumn(name = "goods_category_id"))
    private Set<GoodsCategory> supportedGoods = new LinkedHashSet<>();

    @OneToMany(mappedBy = "warehouse", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC, id ASC")
    private List<WarehouseMedia> media = new ArrayList<>();

    @OneToMany(mappedBy = "warehouse", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("code ASC")
    private List<WarehouseZone> zones = new ArrayList<>();

    public boolean isVerified() {
        return status == WarehouseStatus.VERIFIED;
    }

    public String primaryImageUrl() {
        return media.stream()
                .filter(WarehouseMedia::isPrimaryImage)
                .map(WarehouseMedia::getPublicUrl)
                .findFirst()
                .orElseGet(() -> media.isEmpty() ? null : media.get(0).getPublicUrl());
    }

    public String shortLocation() {
        return (locality == null || locality.isBlank()) ? city : locality + ", " + city;
    }

    public boolean hasCoordinates() {
        return latitude != null && longitude != null;
    }
}
