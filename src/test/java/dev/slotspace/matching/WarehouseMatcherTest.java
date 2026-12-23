package dev.slotspace.matching;

import dev.slotspace.config.SlotSpaceProperties;
import dev.slotspace.domain.Facility;
import dev.slotspace.domain.GoodsCategory;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.enums.AccessPath;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.domain.enums.WarehouseType;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.repository.WarehouseMediaRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.service.ai.ExtractedRequirement;
import dev.slotspace.service.ai.ExtractionSource;
import dev.slotspace.service.allocation.AllocationRequest;
import dev.slotspace.service.allocation.RejectionReason;
import dev.slotspace.service.allocation.SpaceAllocationEngine;
import dev.slotspace.service.allocation.ZoneAllocation;
import dev.slotspace.service.matching.MatchResult;
import dev.slotspace.service.matching.ScoreComponent;
import dev.slotspace.service.matching.WarehouseMatch;
import dev.slotspace.service.matching.WarehouseMatcher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

/**
 * The matchmaker's central promise: eligibility is a filter and preference is
 * a score, and the two never trade off against each other.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WarehouseMatcherTest {

    private static final LocalDate START = LocalDate.of(2027, 4, 1);
    private static final LocalDate END = LocalDate.of(2027, 6, 30);

    @Mock WarehouseRepository warehouses;
    @Mock WarehouseMediaRepository media;
    @Mock GoodsCategoryRepository goodsCategories;
    @Mock SpaceAllocationEngine engine;

    private WarehouseMatcher matcher;

    @BeforeEach
    void setUp() {
        SlotSpaceProperties props = new SlotSpaceProperties();
        matcher = new WarehouseMatcher(warehouses, media, goodsCategories, engine, props);
        when(media.findByWarehouseIdOrderBySortOrderAsc(anyLong())).thenReturn(List.of());
        when(goodsCategories.findByCodeIgnoreCase(any())).thenReturn(java.util.Optional.empty());
    }

    /* ---------------------------------------------------------------- */

    @Test
    @DisplayName("a warehouse with no feasible zone is excluded, not ranked low")
    void ineligibleIsExcludedNotRanked() {
        Warehouse perfect = warehouse(1L, "Right City Store", "Ludhiana", "Punjab", "4.9", 60);
        WarehouseZone zone = zone(perfect, "A1", "2000", "16.00");

        // It is in the right city with the best rating in the set, so on score
        // alone it would lead. It cannot take the goods.
        stub(perfect, ZoneAllocation.rejected(zone,
                List.of(RejectionReason.TEMPERATURE_CONTROL_MISSING)));
        listed(perfect);

        MatchResult result = matcher.match(request("Ludhiana", "1000"));

        assertThat(result.matches()).isEmpty();
        assertThat(result.excluded()).hasSize(1);
        assertThat(result.excluded().get(0).name()).isEqualTo("Right City Store");
        assertThat(result.excluded().get(0).reason()).contains("temperature control");
        assertThat(result.blockers()).isNotEmpty();
    }

    @Test
    @DisplayName("an eligible warehouse in the wrong city beats an ineligible one in the right city")
    void eligibilityOutranksEveryScore() {
        Warehouse here = warehouse(1L, "Right City Store", "Ludhiana", "Punjab", "5.0", 80);
        Warehouse away = warehouse(2L, "Far Store", "Chennai", "Tamil Nadu", "3.0", 2);
        WarehouseZone hereZone = zone(here, "A1", "2000", "10.00");
        WarehouseZone awayZone = zone(away, "B1", "2000", "40.00");

        stub(here, ZoneAllocation.rejected(hereZone, List.of(RejectionReason.GOODS_NOT_SUPPORTED)));
        stub(away, ZoneAllocation.allow(awayZone, new BigDecimal("1400"), new BigDecimal("168000")));
        listed(here, away);

        MatchResult result = matcher.match(request("Ludhiana", "1400"));

        assertThat(result.matches()).hasSize(1);
        assertThat(result.matches().get(0).name()).isEqualTo("Far Store");
        assertThat(result.excluded()).extracting("name").containsExactly("Right City Store");
    }

    @Test
    @DisplayName("the six weights are applied as configured and sum to the total")
    void scoreIsTheWeightedSum() {
        Warehouse w = warehouse(1L, "Store", "Ludhiana", "Punjab", "4.0", 10);
        WarehouseZone z = zone(w, "A1", "2000", "16.00");
        stub(w, ZoneAllocation.allow(z, new BigDecimal("1400"), new BigDecimal("67200")));
        listed(w);

        WarehouseMatch m = matcher.match(request("Ludhiana", "1400")).matches().get(0);

        assertThat(m.components()).extracting(ScoreComponent::name)
                .containsExactly("Location", "Area", "Budget", "Goods", "Facilities", "Rating");

        BigDecimal summed = m.components().stream()
                .map(ScoreComponent::weighted)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(m.score()).isEqualByComparingTo(summed);

        assertThat(m.components().stream().map(ScoreComponent::weight)
                .reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("1.00");
    }

    @Test
    @DisplayName("a factor the customer said nothing about is flagged as changing no ranking")
    void unspokenFactorsAreMarkedNeutral() {
        Warehouse w = warehouse(1L, "Store", "Pune", "Maharashtra", "4.0", 10);
        WarehouseZone z = zone(w, "A1", "2000", "16.00");
        stub(w, ZoneAllocation.allow(z, new BigDecimal("1000"), new BigDecimal("48000")));
        listed(w);

        // no city, no budget, no goods, no facilities
        ExtractedRequirement bare = ExtractedRequirement
                .builder("1000 sq ft", ExtractionSource.RULE_BASED)
                .areaSqft(new BigDecimal("1000")).startDate(START).endDate(END).build();

        WarehouseMatch m = matcher.match(bare).matches().get(0);

        assertThat(named(m, "Location").informative()).isFalse();
        assertThat(named(m, "Budget").informative()).isFalse();
        assertThat(named(m, "Goods").informative()).isFalse();
        assertThat(named(m, "Facilities").informative()).isFalse();
        assertThat(named(m, "Location").explanation()).contains("does not affect the order");
    }

    @Test
    @DisplayName("over budget scores low, says by how much, and leads the card")
    void overBudgetIsStatedNotHidden() {
        Warehouse w = warehouse(1L, "Pricey", "Pune", "Maharashtra", "4.0", 10);
        WarehouseZone z = zone(w, "A1", "2000", "56.00");
        stub(w, ZoneAllocation.allow(z, new BigDecimal("1200"), new BigDecimal("201600")));
        listed(w);

        ExtractedRequirement req = ExtractedRequirement
                .builder("1200 sq ft in Pune under 20000 a month", ExtractionSource.RULE_BASED)
                .city("Pune").areaSqft(new BigDecimal("1200"))
                .monthlyBudget(new BigDecimal("20000"))
                .startDate(START).endDate(END).build();

        WarehouseMatch m = matcher.match(req).matches().get(0);

        assertThat(named(m, "Budget").raw()).isEqualByComparingTo("0.0000");
        assertThat(m.caveats()).anyMatch(c -> c.contains("over your budget"));
        // the worst thing leads, rather than the best
        assertThat(m.headline()).contains("over your");
    }

    @Test
    @DisplayName("a warehouse with no reviews is scored neutrally, not penalised")
    void noReviewsIsNotAFault() {
        Warehouse w = warehouse(1L, "New Store", "Pune", "Maharashtra", "0.00", 0);
        WarehouseZone z = zone(w, "A1", "2000", "16.00");
        stub(w, ZoneAllocation.allow(z, new BigDecimal("1200"), new BigDecimal("57600")));
        listed(w);

        WarehouseMatch m = matcher.match(request("Pune", "1200")).matches().get(0);

        ScoreComponent rating = named(m, "Rating");
        assertThat(rating.raw()).isEqualByComparingTo("0.6000");
        assertThat(rating.informative()).isFalse();
        assertThat(rating.explanation()).contains("rather than marked down");
        assertThat(m.caveats()).contains("No reviews yet.");
    }

    @Test
    @DisplayName("facilities the customer named are not passed to the eligibility pass")
    void facilitiesArePreferencesNotFilters() {
        Warehouse w = warehouse(1L, "Store", "Pune", "Maharashtra", "4.0", 10);
        WarehouseZone z = zone(w, "A1", "2000", "16.00");
        stub(w, ZoneAllocation.allow(z, new BigDecimal("1000"), new BigDecimal("48000")));
        listed(w);

        ExtractedRequirement req = ExtractedRequirement
                .builder("1000 sq ft in Pune with a weighbridge", ExtractionSource.RULE_BASED)
                .city("Pune").areaSqft(new BigDecimal("1000"))
                .facility("WEIGHBRIDGE").startDate(START).endDate(END).build();

        MatchResult result = matcher.match(req);

        // it still appears, and the missing facility is named rather than fatal
        assertThat(result.matches()).hasSize(1);
        assertThat(named(result.matches().get(0), "Facilities").raw())
                .isEqualByComparingTo("0.0000");
        assertThat(result.matches().get(0).caveats()).anyMatch(c -> c.contains("weighbridge"));

        org.mockito.ArgumentCaptor<AllocationRequest> captured =
                org.mockito.ArgumentCaptor.forClass(AllocationRequest.class);
        org.mockito.Mockito.verify(engine).evaluateWarehouse(any(), captured.capture());
        assertThat(captured.getValue().requiredFacilityCodes()).isEmpty();
    }

    @Test
    @DisplayName("without an area it refuses to search rather than guessing one")
    void refusesToGuessTheArea() {
        MatchResult result = matcher.match(ExtractedRequirement
                .builder("somewhere in Pune", ExtractionSource.RULE_BASED).city("Pune").build());

        assertThat(result.matches()).isEmpty();
        assertThat(result.considered()).isZero();
        assertThat(result.blockers()).anyMatch(b -> b.contains("square feet"));
    }

    @Test
    @DisplayName("matches come back best first")
    void ordersByScore() {
        Warehouse good = warehouse(1L, "Good", "Pune", "Maharashtra", "4.8", 40);
        Warehouse poor = warehouse(2L, "Poor", "Chennai", "Tamil Nadu", "2.0", 3);
        stub(good, ZoneAllocation.allow(zone(good, "A1", "1500", "14.00"),
                new BigDecimal("1000"), new BigDecimal("42000")));
        stub(poor, ZoneAllocation.allow(zone(poor, "B1", "9000", "30.00"),
                new BigDecimal("1000"), new BigDecimal("90000")));
        listed(good, poor);

        List<WarehouseMatch> matches = matcher.match(request("Pune", "1000")).matches();

        assertThat(matches).extracting(WarehouseMatch::name).containsExactly("Good", "Poor");
        assertThat(matches.get(0).score()).isGreaterThan(matches.get(1).score());
    }

    @Test
    @DisplayName("asking for temperature control filters, however it was expressed")
    void climateIsAHardRequirement() {
        Warehouse w = warehouse(1L, "Store", "Pune", "Maharashtra", "4.0", 10);
        stub(w, ZoneAllocation.allow(zone(w, "A1", "2000", "16.00"),
                new BigDecimal("1000"), new BigDecimal("48000")));
        listed(w);

        matcher.match(ExtractedRequirement.builder("cold storage", ExtractionSource.LANGUAGE_MODEL)
                .city("Pune").areaSqft(new BigDecimal("1000"))
                .facility("TEMPERATURE_CONTROL").facility("CCTV")
                .startDate(START).endDate(END).build());

        org.mockito.ArgumentCaptor<AllocationRequest> sent =
                org.mockito.ArgumentCaptor.forClass(AllocationRequest.class);
        org.mockito.Mockito.verify(engine).evaluateWarehouse(any(), sent.capture());
        assertThat(sent.getValue().requiredFacilityCodes()).containsExactly("TEMPERATURE_CONTROL");
    }

    @Test
    @DisplayName("a zone must accept every category of goods, not just the first")
    void everyCategoryMustBeAccepted() {
        Warehouse w = warehouse(1L, "Store", "Pune", "Maharashtra", "4.0", 10);
        WarehouseZone z = zone(w, "A1", "2000", "16.00");
        listed(w);
        goods("GARMENTS", 1L);
        goods("FROZEN", 2L);
        when(engine.evaluateWarehouse(any(), any())).thenAnswer(call -> {
            AllocationRequest r = call.getArgument(1);
            return List.of(r.goodsCategoryId() == 2L
                    ? ZoneAllocation.rejected(z, List.of(RejectionReason.GOODS_NOT_SUPPORTED))
                    : ZoneAllocation.allow(z, new BigDecimal("1000"), new BigDecimal("48000")));
        });

        for (List<String> order : List.of(List.of("GARMENTS", "FROZEN"), List.of("FROZEN", "GARMENTS"))) {
            ExtractedRequirement.Builder b = ExtractedRequirement
                    .builder("both", ExtractionSource.RULE_BASED).city("Pune")
                    .areaSqft(new BigDecimal("1000")).startDate(START).endDate(END);
            order.forEach(b::goods);
            MatchResult result = matcher.match(b.build());
            assertThat(result.matches()).as(order.toString()).isEmpty();
            assertThat(result.excluded()).hasSize(1);
        }
    }

    @Test
    @DisplayName("dates the customer did not give are declared, and carried to the result")
    void assumedDatesAreDeclared() {
        listed(warehouse(1L, "Store", "Pune", "Maharashtra", "4.0", 10));

        ExtractedRequirement searched = matcher.match(ExtractedRequirement
                .builder("1000 sq ft", ExtractionSource.RULE_BASED)
                .areaSqft(new BigDecimal("1000")).build()).requirement();

        assertThat(searched.days()).isEqualTo(30);
        assertThat(searched.assumptions())
                .anyMatch(a -> a.contains(searched.startDate().toString()));
    }

    /* ---------------------------------------------------------------- */

    private void goods(String code, Long id) {
        GoodsCategory g = new GoodsCategory();
        g.setId(id);
        g.setCode(code);
        when(goodsCategories.findByCodeIgnoreCase(code)).thenReturn(java.util.Optional.of(g));
    }

    private ScoreComponent named(WarehouseMatch m, String name) {
        return m.components().stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
    }

    private ExtractedRequirement request(String city, String area) {
        return ExtractedRequirement.builder(area + " sq ft in " + city, ExtractionSource.RULE_BASED)
                .city(city).areaSqft(new BigDecimal(area))
                .startDate(START).endDate(END).build();
    }

    private void listed(Warehouse... all) {
        Page<Warehouse> page = new PageImpl<>(List.of(all));
        when(warehouses.findByStatus(org.mockito.ArgumentMatchers.eq(WarehouseStatus.VERIFIED),
                any(Pageable.class))).thenReturn(page);
    }

    private void stub(Warehouse w, ZoneAllocation verdict) {
        when(engine.evaluateWarehouse(org.mockito.ArgumentMatchers.eq(w), any()))
                .thenReturn(List.of(verdict));
    }

    private Warehouse warehouse(Long id, String name, String city, String state,
                                String rating, int reviews) {
        Warehouse w = new Warehouse();
        w.setId(id);
        w.setSlug(name.toLowerCase().replace(' ', '-'));
        w.setName(name);
        w.setCity(city);
        w.setState(state);
        w.setLocality("Industrial Area");
        w.setWarehouseType(WarehouseType.GENERAL);
        w.setStatus(WarehouseStatus.VERIFIED);
        w.setRatingAverage(new BigDecimal(rating));
        w.setRatingCount(reviews);
        w.setFacilities(new java.util.LinkedHashSet<>(Set.<Facility>of()));
        return w;
    }

    private WarehouseZone zone(Warehouse w, String code, String area, String rate) {
        WarehouseZone z = new WarehouseZone();
        z.setId(Math.abs((long) (w.getId() + code).hashCode()));
        z.setWarehouse(w);
        z.setCode(code);
        z.setName("Bay " + code);
        z.setLengthFt(new BigDecimal("60"));
        z.setWidthFt(new BigDecimal("40"));
        z.setHeightFt(new BigDecimal("28"));
        z.setUsableAreaSqft(new BigDecimal(area));
        z.setPalletCapacity(400);
        z.setAccessPath(AccessPath.DOCK_ADJACENT);
        z.setPricePerSqftMonth(new BigDecimal(rate));
        z.setMinBookingDays(30);
        z.setStatus(ZoneStatus.ACTIVE);
        z.setAllowedGoods(new java.util.LinkedHashSet<>(Set.<GoodsCategory>of()));
        return z;
    }
}
