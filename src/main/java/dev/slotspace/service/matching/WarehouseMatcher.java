package dev.slotspace.service.matching;

import dev.slotspace.config.SlotSpaceProperties;
import dev.slotspace.domain.Facility;
import dev.slotspace.domain.GoodsCategory;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseMedia;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.repository.WarehouseMediaRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.service.ai.ExtractedRequirement;
import dev.slotspace.service.allocation.AllocationRequest;
import dev.slotspace.service.allocation.SpaceAllocationEngine;
import dev.slotspace.service.allocation.ZoneAllocation;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Ranks real warehouses against a customer's requirements.
 *
 * <h2>Eligibility is a filter; preference is a score</h2>
 *
 * <p>These are two separate passes and they are never mixed. The first asks
 * whether a zone <em>can physically take the consignment</em> — area, floor
 * dimensions, clear height, pallet capacity, goods compatibility, temperature
 * and humidity, hazardous handling, forklift access, the owner's minimum stay,
 * blackouts, and whether another booking already holds it. That pass is
 * {@link SpaceAllocationEngine}, it returns reasons, and anything it refuses is
 * removed from the list. It is not a penalty and it cannot be outweighed: a
 * warehouse that cannot hold the goods does not appear, however good it looks
 * on every other measure.
 *
 * <p>Only what survives is scored, on the six weighted factors below. Scoring
 * decides the order of eligible options; it never promotes an ineligible one.
 *
 * <h2>The weights</h2>
 *
 * <p>Configured in {@code slotspace.scoring} and validated at startup to sum to
 * 1.0, so they can be tuned without touching this class:
 *
 * <ul>
 *   <li><b>Location 25%</b> — same city, same state, or further afield.</li>
 *   <li><b>Area 25%</b> — how aptly the zone's size suits the consignment.</li>
 *   <li><b>Budget 20%</b> — the owner's own rate against what the customer
 *       said they can spend.</li>
 *   <li><b>Goods 15%</b> — whether the zone is set up for these goods
 *       specifically, rather than merely able to accept them.</li>
 *   <li><b>Facilities 10%</b> — how many of the facilities asked for are
 *       present.</li>
 *   <li><b>Rating 5%</b> — the owner's reviews, with no reviews scored as
 *       neutral rather than as a fault.</li>
 * </ul>
 *
 * <p>A factor the customer said nothing about is scored flat across every
 * candidate and marked {@code informative = false}. It therefore changes no
 * ranking, and the page says so instead of implying it did work.
 *
 * <h2>Why facilities are a preference here</h2>
 *
 * <p>Facilities the customer mentions are scored, not filtered, because a
 * missing weighbridge should not hide an otherwise ideal warehouse. The
 * physical necessities are different: temperature control for frozen goods, or
 * hazardous certification for hazardous chemicals, are not preferences, and
 * those stay in the eligibility pass where they cannot be outscored.
 */
@Service
public class WarehouseMatcher {

    /** Enough to rank well without scanning a catalogue of any size. */
    private static final int CANDIDATE_LIMIT = 100;
    private static final int RESULT_LIMIT = 12;

    /** Below this, a factor is bad enough to lead the card. */
    private static final double POOR = 0.35;

    private static final Comparator<WarehouseMatch> BEST_FIRST =
            Comparator.comparing(WarehouseMatch::score).reversed()
                    .thenComparing(WarehouseMatch::estimatedTotal);

    /** Used only when the customer gave no dates at all; declared as an assumption. */
    private static final int ASSUMED_DAYS = 30;

    private final WarehouseRepository warehouses;
    private final WarehouseMediaRepository media;
    private final GoodsCategoryRepository goodsCategories;
    private final SpaceAllocationEngine engine;
    private final SlotSpaceProperties.Scoring weights;

    public WarehouseMatcher(WarehouseRepository warehouses,
                            WarehouseMediaRepository media,
                            GoodsCategoryRepository goodsCategories,
                            SpaceAllocationEngine engine,
                            SlotSpaceProperties properties) {
        this.warehouses = warehouses;
        this.media = media;
        this.goodsCategories = goodsCategories;
        this.engine = engine;
        this.weights = properties.getScoring();
    }

    /**
     * Runs both passes in one transaction, so zones and their goods are fetched
     * and mapped before anything leaves it.
     */
    @Transactional(readOnly = true)
    public MatchResult match(ExtractedRequirement asked) {
        List<String> blockers = new ArrayList<>();

        if (asked.areaSqft() == null) {
            blockers.add("Tell me roughly how much floor area you need, in square feet. "
                    + "Without it there is no way to tell which zones can hold your goods.");
            return new MatchResult(asked, List.of(), 0, List.of(), blockers);
        }

        ExtractedRequirement req = withSearchableDates(asked);
        List<AllocationRequest> hardNeeds = buildAllocationRequests(req);

        List<Warehouse> candidates = warehouses
                .findCandidates(req.areaSqft(), req.startDate(), req.endDate(), req.city() == null ? "" : req.city(),
                        BookingStatus.HOLDING_STATUSES, Pageable.ofSize(CANDIDATE_LIMIT));

        // The customer names a city, not a state. The state is read back from
        // the catalogue, so "same state" means something checkable.
        String requestedState = candidates.stream()
                .filter(c -> req.city() != null && req.city().equalsIgnoreCase(c.getCity()))
                .map(Warehouse::getState)
                .filter(java.util.Objects::nonNull)
                .findFirst()
                .orElse(null);

        List<WarehouseMatch> matches = new ArrayList<>();
        List<ExcludedWarehouse> excluded = new ArrayList<>();

        for (Warehouse w : candidates) {
            List<ZoneAllocation> verdicts = verdicts(w, hardNeeds);
            String image = media.findPublicFor(w.getId()).stream()
                    .map(WarehouseMedia::getThumbUrl).findFirst().orElse(null);

            // Every zone that can take the goods is scored, and the warehouse
            // is represented by its best one. Zones that cannot never get here.
            Optional<WarehouseMatch> best = verdicts.stream()
                    .filter(ZoneAllocation::feasible)
                    .map(z -> score(w, z, req, requestedState, image))
                    .min(BEST_FIRST);

            if (best.isEmpty()) {
                excluded.add(new ExcludedWarehouse(w.getName(), w.getCity(),
                        commonestReason(verdicts)));
                continue;
            }
            matches.add(best.get());
        }

        matches.sort(BEST_FIRST);

        if (matches.isEmpty() && !candidates.isEmpty()) {
            blockers.add("No listed warehouse has a zone that can take "
                    + rupees(req.areaSqft())
                    + " sq ft of these goods on those dates. What ruled each one "
                    + "out is listed below.");
        }

        return new MatchResult(req,
                matches.size() > RESULT_LIMIT ? matches.subList(0, RESULT_LIMIT) : matches,
                candidates.size(), excluded, blockers);
    }

    /**
     * Dates that can be searched. Anything filled in or moved here is recorded
     * as an assumption on the requirement, which is what the page displays and
     * what the booking link carries, so the customer never sees a price for
     * dates they were not told about.
     */
    private ExtractedRequirement withSearchableDates(ExtractedRequirement req) {
        LocalDate today = LocalDate.now();
        LocalDate start = req.startDate();
        LocalDate end = req.endDate();
        List<String> why = new ArrayList<>();

        if (end != null && (end.isBefore(today) || (start != null && end.isBefore(start)))) {
            why.add("The end date could not be used");
            end = null;
        }
        if (start == null) {
            start = today.plusDays(7);
            if (end != null && start.isAfter(end)) {
                start = today;
            }
            why.add("No start date was given");
        } else if (start.isBefore(today)) {
            start = today;
            why.add("The start date had already passed");
        }
        if (end == null) {
            end = start.plusDays(ASSUMED_DAYS - 1L);
            why.add("no usable length of stay was given, so " + ASSUMED_DAYS + " days are assumed");
        }
        if (why.isEmpty()) {
            return req;
        }
        return req.withDates(start, end, String.join("; ", why)
                + ". This searches " + start + " to " + end + ".");
    }

    /**
     * The hard requirements, one request per category of goods. A customer
     * storing two kinds of goods needs a zone that accepts both, so a zone has
     * to pass every one of these.
     *
     * <p>Ordinary facilities are deliberately absent: they are preferences and
     * are scored. Temperature control, humidity control and hazardous
     * certification are not preferences, and go in here.
     */
    private List<AllocationRequest> buildAllocationRequests(ExtractedRequirement req) {
        boolean forklift = Boolean.TRUE.equals(req.needsForklift())
                || (req.palletCount() != null && req.palletCount() > 0);

        List<Long> goodsIds = new ArrayList<>(req.goodsCodes().stream()
                .map(goodsCategories::findByCodeIgnoreCase)
                .flatMap(Optional::stream)
                .map(GoodsCategory::getId)
                .toList());
        if (goodsIds.isEmpty()) {
            goodsIds.add(null);
        }
        return goodsIds.stream()
                .map(id -> new AllocationRequest(req.areaSqft(), req.startDate(), req.endDate(),
                        id, req.palletCount(), req.hardFacilityCodes(), forklift,
                        req.minHeightFt()))
                .toList();
    }

    /** One verdict per zone: feasible only if it passed every request. */
    private List<ZoneAllocation> verdicts(Warehouse w, List<AllocationRequest> hardNeeds) {
        Map<Long, ZoneAllocation> byZone = new LinkedHashMap<>();
        for (AllocationRequest need : hardNeeds) {
            for (ZoneAllocation v : engine.evaluateWarehouse(w, need)) {
                byZone.merge(v.zone().getId(), v, WarehouseMatcher::stricter);
            }
        }
        return List.copyOf(byZone.values());
    }

    private static ZoneAllocation stricter(ZoneAllocation a, ZoneAllocation b) {
        if (a.feasible() && b.feasible()) {
            return a;
        }
        return ZoneAllocation.rejected(a.zone(), Stream
                .concat(a.rejections().stream(), b.rejections().stream()).distinct().toList());
    }

    /* ================================================================
       Scoring. Each factor returns 0..1 and carries its own sentence.
       ================================================================ */

    private WarehouseMatch score(Warehouse w, ZoneAllocation best,
                                 ExtractedRequirement req, String requestedState,
                                 String image) {

        List<ScoreComponent> components = new ArrayList<>();
        List<String> caveats = new ArrayList<>();

        components.add(locationScore(w, req, requestedState, caveats));
        components.add(areaScore(best, req));
        components.add(budgetScore(best, req, caveats));
        components.add(goodsScore(best, req));
        components.add(facilitiesScore(w, req, caveats));
        components.add(ratingScore(w, caveats));

        BigDecimal total = components.stream()
                .map(ScoreComponent::weighted)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(4, RoundingMode.HALF_UP);

        BigDecimal monthly = monthlyCost(best, req.areaSqft());
        return new WarehouseMatch(
                w.getId(), w.getSlug(), w.getName(), w.getCity(), w.getLocality(),
                w.getWarehouseType().name(), w.getRatingAverage(), w.getRatingCount(),
                w.isVerified(), image,
                best.zone().getId(), best.zone().getCode(), best.zone().getName(),
                best.zone().getUsableAreaSqft(), best.zone().getHeightFt(),
                best.zone().getPricePerSqftMonth(),
                best.estimatedPrice(), monthly,
                best.utilisation().multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP),
                total, components, headline(components), caveats);
    }

    /**
     * Location. The city the customer named is scored rather than filtered, so
     * that someone whose own town has no listing still sees the nearest places
     * we serve — clearly labelled as being somewhere else, and ranked below
     * everything in the right city.
     */
    private ScoreComponent locationScore(Warehouse w, ExtractedRequirement req,
                                         String requestedState, List<String> caveats) {
        if (req.city() == null) {
            return ScoreComponent.neutral("Location", 0.6, weights.getLocationWeight(),
                    "You did not say where, so location scores the same for every "
                    + "option here and does not affect the order.");
        }
        if (req.city().equalsIgnoreCase(w.getCity())) {
            return ScoreComponent.of("Location", 1.0, weights.getLocationWeight(),
                    "In " + w.getCity() + ", the city you asked for.");
        }
        if (requestedState != null && requestedState.equalsIgnoreCase(w.getState())) {
            caveats.add("In " + w.getCity() + ", not " + req.city() + ".");
            return ScoreComponent.of("Location", 0.5, weights.getLocationWeight(),
                    "In " + w.getCity() + " rather than " + req.city()
                    + ", though the same state.");
        }
        caveats.add("In " + w.getCity() + ", not " + req.city() + ".");
        return ScoreComponent.of("Location", 0.15, weights.getLocationWeight(),
                "In " + w.getCity() + ", a different part of the country from "
                + req.city() + ".");
    }

    /**
     * Area. A zone barely larger than the consignment leaves no room to work;
     * one many times larger is a poor use of the owner's floor and a weaker
     * match. The comfortable band in between scores highest.
     */
    private ScoreComponent areaScore(ZoneAllocation best, ExtractedRequirement req) {
        double used = best.utilisation().doubleValue();
        String zoneArea = rupees(best.zone().getUsableAreaSqft());
        String need = rupees(req.areaSqft());

        if (used >= 0.90) {
            return ScoreComponent.of("Area", 0.85, weights.getAreaWeight(),
                    "Your " + need + " sq ft nearly fills this " + zoneArea
                    + " sq ft zone, so there is little room to move around the goods.");
        }
        if (used >= 0.60) {
            return ScoreComponent.of("Area", 1.0, weights.getAreaWeight(),
                    "Your " + need + " sq ft sits comfortably in this " + zoneArea
                    + " sq ft zone, with working room to spare.");
        }
        if (used >= 0.30) {
            return ScoreComponent.of("Area", 0.70, weights.getAreaWeight(),
                    "This " + zoneArea + " sq ft zone is larger than your " + need
                    + " sq ft needs, so some of it goes unused.");
        }
        return ScoreComponent.of("Area", 0.40, weights.getAreaWeight(),
                "This " + zoneArea + " sq ft zone is much larger than the " + need
                + " sq ft you need; a smaller zone would suit you better.");
    }

    /**
     * Budget. Over budget is a lower score and a stated caveat, never a hidden
     * one: the page says how much over, in rupees.
     */
    private ScoreComponent budgetScore(ZoneAllocation best, ExtractedRequirement req,
                                       List<String> caveats) {
        BigDecimal monthly = monthlyCost(best, req.areaSqft());

        if (req.monthlyBudget() == null || req.monthlyBudget().signum() <= 0) {
            return ScoreComponent.neutral("Budget", 0.6, weights.getBudgetWeight(),
                    "You did not give a budget, so price scores the same for every "
                    + "option here. This one works out at ₹"
                    + rupees(monthly) + " a month.");
        }

        double ratio = monthly.divide(req.monthlyBudget(), 4, RoundingMode.HALF_UP).doubleValue();
        String budget = rupees(req.monthlyBudget());
        String cost = rupees(monthly);

        if (ratio <= 0.70) {
            return ScoreComponent.of("Budget", 1.0, weights.getBudgetWeight(),
                    "₹" + cost + " a month, comfortably under your ₹" + budget + ".");
        }
        if (ratio <= 1.0) {
            double raw = 1.0 - ((ratio - 0.70) / 0.30) * 0.20;   // 1.00 down to 0.80
            return ScoreComponent.of("Budget", raw, weights.getBudgetWeight(),
                    "₹" + cost + " a month, within your ₹" + budget + ".");
        }
        String over = rupees(monthly.subtract(req.monthlyBudget()));
        caveats.add("₹" + over + " a month over your budget.");
        if (ratio <= 1.20) {
            double raw = 0.40 * (1.20 - ratio) / 0.20;           // 0.40 down to 0
            return ScoreComponent.of("Budget", raw, weights.getBudgetWeight(),
                    "₹" + cost + " a month, which is ₹" + over + " over your ₹" + budget + ".");
        }
        return ScoreComponent.of("Budget", 0.0, weights.getBudgetWeight(),
                "₹" + cost + " a month, well over your ₹" + budget + " — ₹" + over + " more.");
    }

    /**
     * Goods. Anything scored here already passed the compatibility filter, so
     * this rewards a zone set up for these goods in particular over one that
     * merely accepts everything.
     */
    private ScoreComponent goodsScore(ZoneAllocation best, ExtractedRequirement req) {
        if (req.goodsCodes().isEmpty()) {
            return ScoreComponent.neutral("Goods", 0.6, weights.getGoodsWeight(),
                    "You did not say what you are storing, so this scores the same "
                    + "for every option here.");
        }
        Set<String> allowed = best.zone().getAllowedGoods().stream()
                .map(GoodsCategory::getCode)
                .map(c -> c.toUpperCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));

        if (allowed.isEmpty()) {
            return ScoreComponent.of("Goods", 0.85, weights.getGoodsWeight(),
                    "This zone takes any goods the warehouse accepts, yours included.");
        }
        long named = req.goodsCodes().stream()
                .filter(c -> allowed.contains(c.toUpperCase(Locale.ROOT)))
                .count();
        if (named == req.goodsCodes().size()) {
            return ScoreComponent.of("Goods", 1.0, weights.getGoodsWeight(),
                    "This zone is listed specifically for the goods you described.");
        }
        double raw = 0.6 + 0.4 * ((double) named / req.goodsCodes().size());
        return ScoreComponent.of("Goods", raw, weights.getGoodsWeight(),
                "This zone is listed for " + named + " of the "
                + req.goodsCodes().size() + " categories you described.");
    }

    /**
     * Facilities. A preference, not a filter — see the class note. What is
     * missing is named, so the gap is visible rather than buried in a number.
     */
    private ScoreComponent facilitiesScore(Warehouse w, ExtractedRequirement req,
                                           List<String> caveats) {
        if (req.facilityCodes().isEmpty()) {
            return ScoreComponent.neutral("Facilities", 0.6, weights.getFacilitiesWeight(),
                    "You asked for no particular facilities, so this scores the same "
                    + "for every option here.");
        }
        Set<String> present = w.getFacilities().stream()
                .map(Facility::getCode)
                .map(c -> c.toUpperCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));

        List<String> missing = req.facilityCodes().stream()
                .filter(c -> !present.contains(c.toUpperCase(Locale.ROOT)))
                .map(WarehouseMatcher::readable)
                .toList();

        int wanted = req.facilityCodes().size();
        int got = wanted - missing.size();
        double raw = wanted == 0 ? 1.0 : (double) got / wanted;

        if (missing.isEmpty()) {
            return ScoreComponent.of("Facilities", 1.0, weights.getFacilitiesWeight(),
                    wanted == 1
                            ? "Has the facility you asked for."
                            : "Has all " + wanted + " facilities you asked for.");
        }
        caveats.add("No " + String.join(", no ", missing) + ".");
        return ScoreComponent.of("Facilities", raw, weights.getFacilitiesWeight(),
                "Has " + got + " of the " + wanted + " facilities you asked for; "
                + "missing " + String.join(", ", missing) + ".");
    }

    /**
     * Rating. A warehouse with no reviews is scored neutrally rather than
     * badly: an absence of evidence is not evidence of a poor warehouse, and
     * penalising it would quietly bury every new listing.
     */
    private ScoreComponent ratingScore(Warehouse w, List<String> caveats) {
        if (w.getRatingCount() == 0) {
            caveats.add("No reviews yet.");
            return ScoreComponent.neutral("Rating", 0.6, weights.getRatingWeight(),
                    "No reviews yet, so this is scored neutrally rather than marked down.");
        }
        double raw = w.getRatingAverage().doubleValue() / 5.0;
        String noun = w.getRatingCount() == 1 ? "review" : "reviews";
        return ScoreComponent.of("Rating", raw, weights.getRatingWeight(),
                w.getRatingAverage().setScale(1, RoundingMode.HALF_UP)
                + " out of 5 from " + w.getRatingCount() + " " + noun + ".");
    }

    /* ================================================================ */

    /**
     * The one sentence the card leads with.
     *
     * <p>When something scored badly, that is what the customer most needs to
     * read, so it leads — a listing three times over budget should not open
     * with how well placed it is. Otherwise the strongest factor leads.
     */
    private String headline(List<ScoreComponent> components) {
        Optional<ScoreComponent> worst = components.stream()
                .filter(ScoreComponent::informative)
                .filter(c -> c.raw().doubleValue() < POOR)
                .min(Comparator.comparing(ScoreComponent::weighted));
        if (worst.isPresent()) {
            return worst.get().explanation();
        }
        return components.stream()
                .filter(ScoreComponent::informative)
                .max(Comparator.comparing(ScoreComponent::weighted))
                .map(ScoreComponent::explanation)
                .orElse("Scored on location, size, price, goods, facilities and reviews.");
    }

    /** Indian grouping, so a figure in a sentence reads the way it is written. */
    private static String rupees(BigDecimal amount) {
        return java.text.NumberFormat
                .getNumberInstance(new Locale("en", "IN"))
                .format(amount.setScale(0, RoundingMode.HALF_UP));
    }

    private BigDecimal monthlyCost(ZoneAllocation best, BigDecimal areaSqft) {
        return best.zone().getPricePerSqftMonth()
                .multiply(areaSqft)
                .setScale(2, RoundingMode.HALF_UP);
    }

    /** The reason that ruled out the most zones, in the customer's words. */
    private String commonestReason(List<ZoneAllocation> verdicts) {
        if (verdicts.isEmpty()) {
            return "This warehouse has no zones on offer.";
        }
        return verdicts.stream()
                .flatMap(v -> v.rejections().stream())
                .collect(java.util.stream.Collectors.groupingBy(
                        r -> r, java.util.stream.Collectors.counting()))
                .entrySet().stream()
                .max(java.util.Map.Entry.comparingByValue())
                .map(e -> e.getKey().message())
                .orElse("No zone here suits the request.");
    }

    private static String readable(String code) {
        return code.replace('_', ' ').toLowerCase(Locale.ROOT);
    }
}
