package dev.slotspace.service.allocation;

import dev.slotspace.domain.Booking;
import dev.slotspace.domain.Facility;
import dev.slotspace.domain.GoodsCategory;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.ZoneBlackout;
import dev.slotspace.domain.enums.AccessPath;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.repository.WarehouseZoneRepository;
import dev.slotspace.repository.ZoneBlackoutRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decides whether a consignment physically fits a zone, and which zone suits it best.
 *
 * <p>The platform never allocates by subtracting occupied square feet from a
 * warehouse total. A warehouse with 600 sq ft unbooked cannot necessarily take
 * a 600 sq ft consignment: that area may be split across three zones, two of
 * them unreachable by forklift and one holding food-grade stock only. Every
 * check below is a hard filter, and each failure carries a reason the customer
 * can read.
 *
 * <p>Concurrency: {@link #lockAndVerify} takes a pessimistic row lock over the
 * conflicting bookings before a new one is written, and the database still
 * carries an exclusion constraint over (zone, date range) for the statuses that
 * hold a zone. Two simultaneous requests therefore cannot both win.
 */
@Service
public class SpaceAllocationEngine {

    /** Clearance left around a consignment inside a zone, as a share of area. */
    private static final BigDecimal MANOEUVRING_ALLOWANCE = new BigDecimal("0.05");

    /** Narrower than this and a bay cannot be stacked and reached at all. */
    private static final double MIN_WORKABLE_WIDTH_FT = 8.0;

    /**
     * How narrow a zone may be relative to the load it takes. At 0.55 a bay
     * roughly three times longer than it is wide still works, while a corridor
     * does not.
     */
    private static final double MIN_ASPECT = 0.55;

    private final BookingRepository bookings;
    private final ZoneBlackoutRepository blackouts;
    private final WarehouseZoneRepository zones;
    private final GoodsCategoryRepository goodsCategories;

    public SpaceAllocationEngine(BookingRepository bookings,
                                 ZoneBlackoutRepository blackouts,
                                 WarehouseZoneRepository zones,
                                 GoodsCategoryRepository goodsCategories) {
        this.bookings = bookings;
        this.blackouts = blackouts;
        this.zones = zones;
        this.goodsCategories = goodsCategories;
    }

    // ------------------------------------------------------------------
    // Public API
    // ------------------------------------------------------------------

    /** Every zone of a warehouse judged against the request, feasible ones first. */
    @Transactional(readOnly = true)
    public List<ZoneAllocation> evaluateWarehouse(Warehouse warehouse, AllocationRequest request) {
        List<WarehouseZone> candidates = zones.findByWarehouseIdOrderByCodeAsc(warehouse.getId());
        return evaluateZones(warehouse, candidates, request);
    }

    /** The single best zone for the request, or empty when none can take it. */
    @Transactional(readOnly = true)
    public Optional<ZoneAllocation> bestZone(Warehouse warehouse, AllocationRequest request) {
        return evaluateWarehouse(warehouse, request).stream()
                .filter(ZoneAllocation::feasible)
                .findFirst();
    }

    @Transactional(readOnly = true)
    public List<ZoneAllocation> evaluateZones(Warehouse warehouse,
                                              List<WarehouseZone> candidates,
                                              AllocationRequest request) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        if (!warehouse.getStatus().isPubliclyListable()) {
            return candidates.stream()
                    .map(z -> ZoneAllocation.rejected(z, List.of(RejectionReason.WAREHOUSE_NOT_LISTED)))
                    .toList();
        }

        List<Long> zoneIds = candidates.stream().map(WarehouseZone::getId).toList();

        Map<Long, List<Booking>> conflictsByZone = bookings
                .findConflictingForZones(zoneIds, request.startDate(), request.endDate(),
                        BookingStatus.HOLDING_STATUSES)
                .stream()
                .collect(Collectors.groupingBy(b -> b.getZone().getId()));

        Map<Long, List<ZoneBlackout>> blackoutsByZone = blackouts
                .findOverlappingForZones(zoneIds, request.startDate(), request.endDate())
                .stream()
                .collect(Collectors.groupingBy(b -> b.getZone().getId()));

        GoodsCategory goods = request.goodsCategoryId() == null
                ? null
                : goodsCategories.findById(request.goodsCategoryId()).orElse(null);

        Set<String> warehouseFacilities = facilityCodes(warehouse);

        List<ZoneAllocation> results = new ArrayList<>(candidates.size());
        for (WarehouseZone zone : candidates) {
            results.add(evaluate(zone, warehouse, request, goods, warehouseFacilities,
                    conflictsByZone.getOrDefault(zone.getId(), List.of()),
                    blackoutsByZone.getOrDefault(zone.getId(), List.of())));
        }

        results.sort(Comparator
                .comparing(ZoneAllocation::feasible).reversed()
                // tightest usable fit first, so large zones stay open for large loads
                .thenComparing(ZoneAllocation::fitScore, Comparator.reverseOrder())
                .thenComparing(a -> a.zone().getCode()));
        return results;
    }

    /**
     * Re-checks a zone inside the booking transaction while holding a write lock
     * on every conflicting booking row. Call this immediately before persisting
     * a booking, and again before confirming one.
     */
    @Transactional
    public ZoneAllocation lockAndVerify(Warehouse warehouse, WarehouseZone zone,
                                        AllocationRequest request) {
        zones.lockById(zone.getId());
        List<Booking> conflicts = bookings.lockConflicting(
                zone.getId(), request.startDate(), request.endDate(), BookingStatus.HOLDING_STATUSES);

        GoodsCategory goods = request.goodsCategoryId() == null
                ? null
                : goodsCategories.findById(request.goodsCategoryId()).orElse(null);

        return evaluate(zone, warehouse, request, goods, facilityCodes(warehouse), conflicts,
                blackouts.findOverlapping(zone.getId(), request.startDate(), request.endDate()));
    }

    /** Price for the whole stay, charged on the area actually taken. */
    public BigDecimal price(WarehouseZone zone, BigDecimal areaSqft, long days) {
        // Divided last: rounding the daily rate first adds paise nobody agreed to.
        return zone.getPricePerSqftMonth()
                .multiply(areaSqft)
                .multiply(BigDecimal.valueOf(days))
                .divide(new BigDecimal("30"), 2, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------
    // The checks
    // ------------------------------------------------------------------

    private ZoneAllocation evaluate(WarehouseZone zone,
                                    Warehouse warehouse,
                                    AllocationRequest request,
                                    GoodsCategory goods,
                                    Set<String> warehouseFacilities,
                                    List<Booking> conflicts,
                                    List<ZoneBlackout> zoneBlackouts) {

        List<RejectionReason> reasons = new ArrayList<>();

        if (zone.getStatus() != ZoneStatus.ACTIVE) {
            reasons.add(RejectionReason.ZONE_INACTIVE);
        }

        BigDecimal needed = withManoeuvringAllowance(request.areaSqft());
        if (zone.getUsableAreaSqft().compareTo(needed) < 0) {
            reasons.add(RejectionReason.AREA_TOO_SMALL);
        }
        if (!footprintFits(zone, needed)) {
            reasons.add(RejectionReason.FOOTPRINT_TOO_SMALL);
        }
        if (request.minHeightFt() != null
                && (zone.getHeightFt() == null
                    || zone.getHeightFt().compareTo(request.minHeightFt()) < 0)) {
            reasons.add(RejectionReason.HEIGHT_TOO_LOW);
        }
        if (request.palletCount() != null && zone.getPalletCapacity() != null
                && request.palletCount() > zone.getPalletCapacity()) {
            reasons.add(RejectionReason.PALLET_CAPACITY_EXCEEDED);
        }

        reasons.addAll(goodsRejections(zone, warehouse, goods, warehouseFacilities));

        if (request.requiresForkliftAccess() && zone.getAccessPath() == AccessPath.MANUAL_ONLY) {
            reasons.add(RejectionReason.ACCESS_UNSUITABLE);
        }

        for (String code : request.requiredFacilityCodes()) {
            String wanted = code.toUpperCase(Locale.ROOT);
            // Climate is a property of the zone; everything else is the building's.
            boolean present = switch (wanted) {
                case "TEMPERATURE_CONTROL" -> zone.isTemperatureControlled();
                case "HUMIDITY_CONTROL" -> zone.isHumidityControlled();
                default -> warehouseFacilities.contains(wanted);
            };
            if (!present) {
                RejectionReason reason = switch (wanted) {
                    case "TEMPERATURE_CONTROL" -> RejectionReason.TEMPERATURE_CONTROL_MISSING;
                    case "HUMIDITY_CONTROL" -> RejectionReason.HUMIDITY_CONTROL_MISSING;
                    case "HAZMAT_CERTIFIED" -> RejectionReason.HAZARDOUS_NOT_PERMITTED;
                    default -> RejectionReason.FACILITY_MISSING;
                };
                if (!reasons.contains(reason)) {
                    reasons.add(reason);
                }
            }
        }

        if (request.days() < zone.getMinBookingDays()) {
            reasons.add(RejectionReason.BELOW_MIN_DURATION);
        }
        if (!zoneBlackouts.isEmpty()) {
            reasons.add(RejectionReason.OWNER_BLACKOUT);
        }
        if (!conflicts.isEmpty()) {
            reasons.add(RejectionReason.ALREADY_BOOKED);
        }

        if (!reasons.isEmpty()) {
            return ZoneAllocation.rejected(zone, reasons);
        }
        return ZoneAllocation.allow(zone, request.areaSqft(),
                price(zone, request.areaSqft(), request.days()));
    }

    private List<RejectionReason> goodsRejections(WarehouseZone zone,
                                                  Warehouse warehouse,
                                                  GoodsCategory goods,
                                                  Set<String> warehouseFacilities) {
        if (goods == null) {
            return List.of();
        }
        List<RejectionReason> reasons = new ArrayList<>();

        boolean zoneAccepts = zone.getAllowedGoods().isEmpty()
                ? warehouse.getSupportedGoods().stream()
                        .anyMatch(g -> g.getId().equals(goods.getId()))
                : zone.getAllowedGoods().stream()
                        .anyMatch(g -> g.getId().equals(goods.getId()));
        if (!zoneAccepts) {
            reasons.add(RejectionReason.GOODS_NOT_SUPPORTED);
        }
        if (goods.isRequiresTemperatureControl()
                && !zone.isTemperatureControlled()) {
            reasons.add(RejectionReason.TEMPERATURE_CONTROL_MISSING);
        }
        if (goods.isRequiresHumidityControl()
                && !zone.isHumidityControlled()) {
            reasons.add(RejectionReason.HUMIDITY_CONTROL_MISSING);
        }
        if (goods.isHazardous() && !warehouseFacilities.contains("HAZMAT_CERTIFIED")) {
            reasons.add(RejectionReason.HAZARDOUS_NOT_PERMITTED);
        }
        return reasons;
    }

    /**
     * A consignment needs room to be moved, not only to stand still: 5% of the
     * requested area is added before the zone is measured against it.
     */
    private BigDecimal withManoeuvringAllowance(BigDecimal areaSqft) {
        return areaSqft.multiply(BigDecimal.ONE.add(MANOEUVRING_ALLOWANCE))
                .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Whether the consignment can actually be laid out in this zone's shape.
     *
     * <p>Two things have to hold. The load must fit inside the zone's gross
     * rectangle at all; and the zone must not be so narrow that the load could
     * only be strung out along it. A 500 sq ft consignment has no business in a
     * 140 ft by 10 ft corridor even though the arithmetic says the area is
     * there, because almost none of that strip can be stacked and reached.
     *
     * <p>Goods are not square, so this does not require a square to fit: that
     * would refuse 2,000 sq ft in a 60 ft by 40 ft bay, which any warehouse
     * would accept. It requires the shorter side to be a workable width — wide
     * enough for a pallet and someone to move around it — and to be at least
     * {@link #MIN_ASPECT} of the load's notional side, which is what rules out
     * the corridor.
     */
    private boolean footprintFits(WarehouseZone zone, BigDecimal neededArea) {
        double length = zone.getLengthFt().doubleValue();
        double width = zone.getWidthFt().doubleValue();
        double shorter = Math.min(length, width);
        double needed = neededArea.doubleValue();

        if (needed > length * width + 0.5) {
            return false;           // it does not fit between the walls at all
        }
        double notionalSide = Math.sqrt(needed);
        double required = Math.max(MIN_WORKABLE_WIDTH_FT, notionalSide * MIN_ASPECT);
        // half a foot of tolerance absorbs rounding, not a real shortfall
        return shorter + 0.5 >= required;
    }

    private Set<String> facilityCodes(Warehouse warehouse) {
        Set<String> codes = new HashSet<>();
        for (Facility f : warehouse.getFacilities()) {
            codes.add(f.getCode().toUpperCase(Locale.ROOT));
        }
        return codes;
    }
}
