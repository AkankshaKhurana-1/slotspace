package dev.slotspace.allocation;

import dev.slotspace.domain.*;
import dev.slotspace.domain.enums.*;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.repository.WarehouseZoneRepository;
import dev.slotspace.repository.ZoneBlackoutRepository;
import dev.slotspace.service.allocation.AllocationRequest;
import dev.slotspace.service.allocation.RejectionReason;
import dev.slotspace.service.allocation.SpaceAllocationEngine;
import dev.slotspace.service.allocation.ZoneAllocation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

/**
 * The allocation engine is the platform's core claim: a booking is only ever
 * offered a zone that can physically take it.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SpaceAllocationEngineTest {

    private static final LocalDate START = LocalDate.of(2027, 3, 1);
    private static final LocalDate END = LocalDate.of(2027, 5, 31);

    @Mock BookingRepository bookings;
    @Mock ZoneBlackoutRepository blackouts;
    @Mock WarehouseZoneRepository zones;
    @Mock GoodsCategoryRepository goodsCategories;

    SpaceAllocationEngine engine;
    Warehouse warehouse;

    @BeforeEach
    void setUp() {
        engine = new SpaceAllocationEngine(bookings, blackouts, zones, goodsCategories);
        warehouse = warehouse(WarehouseStatus.VERIFIED);
        when(bookings.findConflictingForZones(any(), any(), any(), any())).thenReturn(List.of());
        when(blackouts.findOverlappingForZones(any(), any(), any())).thenReturn(List.of());
        when(bookings.lockConflicting(anyLong(), any(), any(), any())).thenReturn(List.of());
        when(blackouts.findOverlapping(anyLong(), any(), any())).thenReturn(List.of());
    }

    @Test
    @DisplayName("a zone with enough usable area and sane dimensions is allocatable")
    void acceptsSuitableZone() {
        WarehouseZone zone = zone("A1", "40", "30", "1000", 200, AccessPath.AISLE);
        stub(zone);

        ZoneAllocation verdict = evaluate(zone, request("500"));

        assertThat(verdict.feasible()).isTrue();
        assertThat(verdict.rejections()).isEmpty();
        assertThat(verdict.spareAreaSqft()).isEqualByComparingTo("500.00");
    }

    @Test
    @DisplayName("area just under the request plus handling clearance is refused")
    void rejectsZoneThatOnlyLooksBigEnough() {
        // 500 sq ft requested needs 525 with the 5% handling allowance
        WarehouseZone zone = zone("A2", "40", "30", "510", 200, AccessPath.AISLE);
        stub(zone);

        ZoneAllocation verdict = evaluate(zone, request("500"));

        assertThat(verdict.feasible()).isFalse();
        assertThat(verdict.rejections()).contains(RejectionReason.AREA_TOO_SMALL);
    }

    @Test
    @DisplayName("a long narrow zone with ample area is refused on footprint")
    void rejectsZoneThatCannotHoldTheFootprint() {
        // 1400 sq ft of area, but only 10 ft across: a 500 sq ft load needs ~22.4 ft
        WarehouseZone zone = zone("B1", "140", "10", "1400", 200, AccessPath.AISLE);
        stub(zone);

        ZoneAllocation verdict = evaluate(zone, request("500"));

        assertThat(verdict.feasible()).isFalse();
        assertThat(verdict.rejections()).contains(RejectionReason.FOOTPRINT_TOO_SMALL);
        assertThat(verdict.firstReason()).contains("floor dimensions");
    }

    @Test
    @DisplayName("a wide bay takes a load that no square would fit in")
    void acceptsRectangularLoadInRectangularBay() {
        // 2,400 sq ft between the walls. A 2,000 sq ft load needs 2,100 with the
        // manoeuvring allowance, which lays out as roughly 52 ft by 40 ft. An
        // earlier version demanded a 46 ft square and refused this bay.
        WarehouseZone zone = zone("A1", "60", "40", "2200", 400, AccessPath.AISLE);
        stub(zone);

        ZoneAllocation verdict = evaluate(zone, request("2000"));

        assertThat(verdict.rejections()).doesNotContain(RejectionReason.FOOTPRINT_TOO_SMALL);
        assertThat(verdict.feasible()).isTrue();
    }

    @Test
    @DisplayName("a load larger than the space between the walls is refused")
    void rejectsLoadBeyondTheGrossRectangle() {
        // 30 by 20 is 600 sq ft between the walls, whatever the usable figure says.
        WarehouseZone zone = zone("D1", "30", "20", "900", 200, AccessPath.AISLE);
        stub(zone);

        assertThat(evaluate(zone, request("700")).rejections())
                .contains(RejectionReason.FOOTPRINT_TOO_SMALL);
    }

    @Test
    @DisplayName("a narrow bay still takes a small load")
    void acceptsSmallLoadInNarrowBay() {
        // 70 by 14 refuses 900 sq ft, but 200 sq ft lays out across it fine.
        WarehouseZone zone = zone("B2", "70", "14", "920", 150, AccessPath.AISLE);
        stub(zone);

        assertThat(evaluate(zone, request("200")).rejections())
                .doesNotContain(RejectionReason.FOOTPRINT_TOO_SMALL);
        assertThat(evaluate(zone, request("900")).rejections())
                .contains(RejectionReason.FOOTPRINT_TOO_SMALL);
    }

    @Test
    @DisplayName("the price is the published formula to the paisa")
    void priceIsExact() {
        WarehouseZone zone = zone("P1", "60", "40", "2200", 200, AccessPath.AISLE);
        zone.setPricePerSqftMonth(new BigDecimal("18.50"));
        assertThat(engine.price(zone, new BigDecimal("1200"), 60)).isEqualByComparingTo("44400.00");
        zone.setPricePerSqftMonth(new BigDecimal("16.00"));
        assertThat(engine.price(zone, new BigDecimal("500"), 45)).isEqualByComparingTo("12000.00");
    }

    @Test
    @DisplayName("an inactive zone is never offered")
    void rejectsInactiveZone() {
        WarehouseZone zone = zone("C1", "40", "30", "1000", 200, AccessPath.AISLE);
        zone.setStatus(ZoneStatus.MAINTENANCE);
        stub(zone);

        assertThat(evaluate(zone, request("400")).rejections())
                .contains(RejectionReason.ZONE_INACTIVE);
    }

    @Test
    @DisplayName("goods the zone does not accept are refused")
    void rejectsUnsupportedGoods() {
        GoodsCategory frozen = goods(9L, "FROZEN_GOODS", false, true, false);
        GoodsCategory garments = goods(1L, "PACKAGED_GARMENTS", false, false, false);
        WarehouseZone zone = zone("D1", "40", "30", "1000", 200, AccessPath.AISLE);
        zone.setAllowedGoods(Set.of(garments));
        stub(zone);
        when(goodsCategories.findById(9L)).thenReturn(Optional.of(frozen));

        ZoneAllocation verdict = evaluate(zone, new AllocationRequest(
                new BigDecimal("400"), START, END, 9L, null, Set.of(), false, null));

        assertThat(verdict.rejections()).contains(RejectionReason.GOODS_NOT_SUPPORTED);
    }

    @Test
    @DisplayName("goods needing temperature control are refused where the zone has none")
    void rejectsWhenClimateControlIsMissing() {
        GoodsCategory chilled = goods(5L, "PERISHABLE_FOOD", false, true, true);
        WarehouseZone zone = zone("E1", "40", "30", "1000", 200, AccessPath.AISLE);
        zone.setAllowedGoods(Set.of(chilled));
        stub(zone);
        when(goodsCategories.findById(5L)).thenReturn(Optional.of(chilled));

        ZoneAllocation verdict = evaluate(zone, new AllocationRequest(
                new BigDecimal("400"), START, END, 5L, null, Set.of(), false, null));

        assertThat(verdict.rejections())
                .contains(RejectionReason.TEMPERATURE_CONTROL_MISSING,
                          RejectionReason.HUMIDITY_CONTROL_MISSING);
    }

    @Test
    @DisplayName("an ambient hall in a cooled building is still ambient")
    void climateBelongsToTheZone() {
        GoodsCategory frozen = goods(6L, "FROZEN_GOODS", false, true, false);
        Facility cooling = new Facility();
        cooling.setCode("TEMPERATURE_CONTROL");
        warehouse.setFacilities(Set.of(cooling));
        when(goodsCategories.findById(6L)).thenReturn(Optional.of(frozen));
        AllocationRequest byGoods = new AllocationRequest(
                new BigDecimal("400"), START, END, 6L, null, Set.of(), false, null);
        AllocationRequest byNeed = new AllocationRequest(new BigDecimal("400"), START, END,
                null, null, Set.of("TEMPERATURE_CONTROL"), false, null);

        WarehouseZone hall = zone("AM1", "40", "30", "1000", 200, AccessPath.AISLE);
        hall.setAllowedGoods(Set.of(frozen));
        stub(hall);
        for (AllocationRequest r : List.of(byGoods, byNeed)) {
            assertThat(evaluate(hall, r).rejections())
                    .containsExactly(RejectionReason.TEMPERATURE_CONTROL_MISSING);
        }

        hall.setTemperatureControlled(true);
        for (AllocationRequest r : List.of(byGoods, byNeed)) {
            assertThat(evaluate(hall, r).feasible()).isTrue();
        }
    }

    @Test
    @DisplayName("a palletised load is refused a manual-access zone")
    void rejectsUnreachableZone() {
        WarehouseZone zone = zone("F1", "40", "30", "1000", 200, AccessPath.MANUAL_ONLY);
        stub(zone);

        ZoneAllocation verdict = evaluate(zone, new AllocationRequest(
                new BigDecimal("400"), START, END, null, null, Set.of(), true, null));

        assertThat(verdict.rejections()).contains(RejectionReason.ACCESS_UNSUITABLE);
    }

    @Test
    @DisplayName("pallet capacity below the request is refused")
    void rejectsOverCapacity() {
        WarehouseZone zone = zone("G1", "40", "30", "1000", 120, AccessPath.AISLE);
        stub(zone);

        ZoneAllocation verdict = evaluate(zone, new AllocationRequest(
                new BigDecimal("400"), START, END, null, 300, Set.of(), false, null));

        assertThat(verdict.rejections()).contains(RejectionReason.PALLET_CAPACITY_EXCEEDED);
    }

    @Test
    @DisplayName("a required facility the warehouse lacks is refused")
    void rejectsMissingFacility() {
        WarehouseZone zone = zone("H1", "40", "30", "1000", 200, AccessPath.AISLE);
        stub(zone);

        ZoneAllocation verdict = evaluate(zone, new AllocationRequest(
                new BigDecimal("400"), START, END, null, null, Set.of("CCTV"), false, null));

        assertThat(verdict.rejections()).contains(RejectionReason.FACILITY_MISSING);
    }

    @Test
    @DisplayName("a stay shorter than the owner's minimum is refused")
    void rejectsShortStay() {
        WarehouseZone zone = zone("I1", "40", "30", "1000", 200, AccessPath.AISLE);
        zone.setMinBookingDays(60);
        stub(zone);

        ZoneAllocation verdict = evaluate(zone, new AllocationRequest(
                new BigDecimal("400"), START, START.plusDays(10), null, null, Set.of(), false, null));

        assertThat(verdict.rejections()).contains(RejectionReason.BELOW_MIN_DURATION);
    }

    @Test
    @DisplayName("an overlapping holding booking blocks the zone")
    void rejectsWhenAlreadyBooked() {
        WarehouseZone zone = zone("J1", "40", "30", "1000", 200, AccessPath.AISLE);
        stub(zone);
        Booking held = new Booking();
        held.setZone(zone);
        held.setStatus(BookingStatus.CONFIRMED);
        when(bookings.findConflictingForZones(any(), any(), any(), any())).thenReturn(List.of(held));

        ZoneAllocation verdict = evaluate(zone, request("400"));

        assertThat(verdict.rejections()).contains(RejectionReason.ALREADY_BOOKED);
    }

    @Test
    @DisplayName("an owner blackout blocks the zone")
    void rejectsDuringBlackout() {
        WarehouseZone zone = zone("K1", "40", "30", "1000", 200, AccessPath.AISLE);
        stub(zone);
        ZoneBlackout blackout = new ZoneBlackout();
        blackout.setZone(zone);
        blackout.setStartDate(START);
        blackout.setEndDate(START.plusDays(5));
        when(blackouts.findOverlappingForZones(any(), any(), any())).thenReturn(List.of(blackout));

        assertThat(evaluate(zone, request("400")).rejections())
                .contains(RejectionReason.OWNER_BLACKOUT);
    }

    @Test
    @DisplayName("no zone of an unlisted warehouse is offered")
    void rejectsUnlistedWarehouse() {
        Warehouse pending = warehouse(WarehouseStatus.PENDING_VERIFICATION);
        WarehouseZone zone = zone("L1", "40", "30", "1000", 200, AccessPath.AISLE);
        zone.setWarehouse(pending);

        List<ZoneAllocation> results = engine.evaluateZones(pending, List.of(zone), request("400"));

        assertThat(results).singleElement()
                .satisfies(r -> assertThat(r.rejections())
                        .containsExactly(RejectionReason.WAREHOUSE_NOT_LISTED));
    }

    @Test
    @DisplayName("feasible zones rank before rejected ones, tightest fit first")
    void ordersByFit() {
        WarehouseZone roomy = zone("M1", "60", "50", "2800", 400, AccessPath.AISLE);
        WarehouseZone snug = zone("M2", "40", "30", "1000", 200, AccessPath.AISLE);
        WarehouseZone tiny = zone("M3", "12", "10", "110", 20, AccessPath.AISLE);
        List.of(roomy, snug, tiny).forEach(this::stub);

        List<ZoneAllocation> results =
                engine.evaluateZones(warehouse, List.of(roomy, snug, tiny), request("800"));

        assertThat(results.get(0).zone().getCode()).isEqualTo("M2");
        assertThat(results.get(0).feasible()).isTrue();
        assertThat(results.get(1).zone().getCode()).isEqualTo("M1");
        assertThat(results.get(2).feasible()).isFalse();
    }

    @Test
    @DisplayName("price is charged on the area taken, pro rata by day")
    void pricesProRata() {
        WarehouseZone zone = zone("N1", "40", "30", "1000", 200, AccessPath.AISLE);
        zone.setPricePerSqftMonth(new BigDecimal("30.00"));

        // 30 days at 30/sq ft/month on 100 sq ft = 3000
        assertThat(engine.price(zone, new BigDecimal("100"), 30))
                .isEqualByComparingTo("3000.00");
        assertThat(engine.price(zone, new BigDecimal("100"), 15))
                .isEqualByComparingTo("1500.00");
    }

    // ---------------------------------------------------------------

    private ZoneAllocation evaluate(WarehouseZone zone, AllocationRequest request) {
        return engine.evaluateZones(zone.getWarehouse(), List.of(zone), request).get(0);
    }

    private AllocationRequest request(String area) {
        return AllocationRequest.of(new BigDecimal(area), START, END);
    }

    private void stub(WarehouseZone zone) {
        zone.setWarehouse(warehouse);
    }

    private Warehouse warehouse(WarehouseStatus status) {
        Warehouse w = new Warehouse();
        w.setId(1L);
        w.setStatus(status);
        w.setName("Test shed");
        return w;
    }

    private WarehouseZone zone(String code, String length, String width,
                               String usable, int pallets, AccessPath access) {
        WarehouseZone z = new WarehouseZone();
        z.setId((long) code.hashCode());
        z.setCode(code);
        z.setName("Zone " + code);
        z.setWarehouse(warehouse);
        z.setLengthFt(new BigDecimal(length));
        z.setWidthFt(new BigDecimal(width));
        z.setHeightFt(new BigDecimal("24"));
        z.setUsableAreaSqft(new BigDecimal(usable));
        z.setPalletCapacity(pallets);
        z.setAccessPath(access);
        z.setPricePerSqftMonth(new BigDecimal("15.00"));
        z.setMinBookingDays(30);
        z.setStatus(ZoneStatus.ACTIVE);
        return z;
    }

    private GoodsCategory goods(Long id, String code, boolean hazardous,
                                boolean temp, boolean humidity) {
        GoodsCategory g = new GoodsCategory();
        g.setId(id);
        g.setCode(code);
        g.setName(code);
        g.setHazardous(hazardous);
        g.setRequiresTemperatureControl(temp);
        g.setRequiresHumidityControl(humidity);
        return g;
    }
}
