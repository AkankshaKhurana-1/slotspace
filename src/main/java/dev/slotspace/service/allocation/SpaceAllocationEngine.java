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
        BigDecimal perDayPerSqft = zone.getPricePerSqftMonth()
                .divide(new BigDecimal("30"), 6, RoundingMode.HALF_UP);
        return perDayPerSqft
                .multiply(areaSqft)
                .multiply(BigDecimal.valueOf(days))
                .setScale(2, RoundingMode.HALF_UP);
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
            if (!warehouseFacilities.contains(code.toUpperCase(Locale.ROOT))) {
                reasons.add(RejectionReason.FACILITY_MISSING);
                break;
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
                && !warehouseFacilities.contains("TEMPERATURE_CONTROL")) {
            reasons.add(RejectionReason.TEMPERATURE_CONTROL_MISSING);
        }
        if (goods.isRequiresHumidityControl()
                && !warehouseFacilities.contains("HUMIDITY_CONTROL")) {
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
     * Area alone can mislead: a long, narrow zone may have enough square feet
     * yet no side long enough for the load. The consignment is treated as a
     * square of the requested area and must fit within the zone's shorter side.
     */
    private boolean footprintFits(WarehouseZone zone, BigDecimal neededArea) {
        double side = Math.sqrt(neededArea.doubleValue());
        double shorter = Math.min(zone.getLengthFt().doubleValue(), zone.getWidthFt().doubleValue());
        // half a foot of tolerance absorbs rounding, not a real shortfall
        return shorter + 0.5 >= side;
    }

    private Set<String> facilityCodes(Warehouse warehouse) {
        Set<String> codes = new HashSet<>();
        for (Facility f : warehouse.getFacilities()) {
            codes.add(f.getCode().toUpperCase(Locale.ROOT));
        }
        return codes;
    }
}
