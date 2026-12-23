package dev.slotspace.service;

import dev.slotspace.domain.GoodsCategory;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseMedia;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.repository.SavedWarehouseRepository;
import dev.slotspace.repository.WarehouseMediaRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.service.allocation.AllocationRequest;
import dev.slotspace.service.allocation.SpaceAllocationEngine;
import dev.slotspace.service.allocation.ZoneAllocation;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.IntStream;

import static dev.slotspace.service.ListingWords.climate;
import static dev.slotspace.service.ListingWords.least;
import static dev.slotspace.service.ListingWords.most;
import static dev.slotspace.service.ListingWords.number;
import static dev.slotspace.service.ListingWords.plain;

/**
 * Sets listed warehouses side by side. Whether a zone is free, whether it fits
 * and what it would cost all come from the allocation engine a booking goes
 * through, so this page cannot promise what a request would refuse.
 */
@Service
public class ComparisonService {

    public static final int MOST = 4;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private final WarehouseRepository warehouses;
    private final WarehouseMediaRepository media;
    private final SavedWarehouseRepository saved;
    private final SpaceAllocationEngine engine;

    public ComparisonService(WarehouseRepository warehouses, WarehouseMediaRepository media,
                             SavedWarehouseRepository saved, SpaceAllocationEngine engine) {
        this.warehouses = warehouses;
        this.media = media;
        this.saved = saved;
        this.engine = engine;
    }

    /** What the visitor needs. Without an area only the dates and goods are judged. */
    public record Need(BigDecimal area, LocalDate from, LocalDate to, Long goodsId) {
        public long days() {
            return java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1;
        }
    }

    /** @param missing how many of the warehouses asked for are not listed */
    public record Comparison(List<Column> columns, List<Group> groups, BigDecimal planWidth, BigDecimal planDepth,
                             int missing) {}

    public record Column(Long id, String slug, String name, String place, String photo, boolean saved, List<Zone> plan) {
        public String planLabel() {
            return "Floor plan of " + name + ". " + String.join(", ", plan.stream()
                    .map(z -> z.code() + (z.free() ? " can be requested" : " cannot")).toList()) + ".";
        }
    }

    /** @param why the first reason it cannot be requested, or null when it can */
    public record Zone(String code, BigDecimal x, BigDecimal y, BigDecimal length, BigDecimal width, String why) {
        public boolean free() {
            return why == null;
        }
    }

    public record Group(String title, List<Row> rows) {}

    public record Row(String label, List<Cell> cells) {
        public boolean differs() {
            return cells.stream().map(c -> c.text() + c.note() + c.has()).distinct().count() > 1;
        }
    }

    /** @param has set where the answer is only whether something is there */
    public record Cell(String text, String note, String best, Boolean has) {
        static Cell of(String text) {
            return new Cell(text, null, null, null);
        }

        Cell note(String more) {
            return new Cell(text, more, best, has);
        }

        Cell best(String tag) {
            return new Cell(text, note, tag, has);
        }
    }

    /** One warehouse with its zones on offer and the engine's verdict on each. */
    private record Side(Warehouse w, List<WarehouseZone> zones, List<ZoneAllocation> verdicts, boolean asked) {
        boolean open(ZoneAllocation v) {
            return asked ? v.feasible() : v.feasibleForLongEnough();
        }

        List<ZoneAllocation> fitting() {
            return verdicts.stream().filter(this::open).toList();
        }

        Optional<ZoneAllocation> cheapest() {
            return fitting().stream().min(Comparator.comparing(ZoneAllocation::estimatedPrice)
                    .thenComparing(v -> v.zone().getCode()));
        }
    }

    /**
     * @param slugs the warehouses, in the order to show them; repeats and any past the limit are dropped
     * @param need  null to look at the next 30 days
     */
    @Transactional(readOnly = true)
    public Comparison compare(List<String> slugs, Need need, Long viewer) {
        List<String> wanted = slugs.stream().filter(s -> s != null && !s.isBlank()).distinct().limit(MOST).toList();
        LocalDate today = LocalDate.now();
        boolean sized = need != null && need.area() != null;
        AllocationRequest request = need == null
                ? AllocationRequest.of(BigDecimal.ONE, today, today.plusDays(29))
                : new AllocationRequest(sized ? need.area() : BigDecimal.ONE, need.from(), need.to(), need.goodsId(),
                        null, Set.of(), false, null);

        List<Side> sides = wanted.stream().map(warehouses::findBySlug).flatMap(Optional::stream)
                .filter(Warehouse::isVerified).map(w -> {
                    List<ZoneAllocation> verdicts = engine.evaluateWarehouse(w, request).stream()
                            .filter(v -> v.zone().getStatus() == ZoneStatus.ACTIVE)
                            .sorted(Comparator.comparing(v -> v.zone().getCode())).toList();
                    return new Side(w, verdicts.stream().map(ZoneAllocation::zone).toList(), verdicts, need != null);
                }).toList();

        Set<Long> mine = viewer == null ? Set.of() : Set.copyOf(saved.findWarehouseIds(viewer));
        List<Column> columns = sides.stream().map(s -> column(s, mine)).toList();
        List<Group> groups = sides.isEmpty() ? List.of() : List.of(
                new Group("Cost", cost(sides, need, sized)),
                new Group("Space", space(sides, need, sized)),
                new Group("Goods", goods(sides)),
                new Group("Facilities", facilities(sides)),
                new Group("Trust", trust(sides)));
        return new Comparison(columns, groups, extent(columns, Zone::x, Zone::length),
                extent(columns, Zone::y, Zone::width), wanted.size() - sides.size());
    }

    private Column column(Side s, Set<Long> mine) {
        String photo = media.findPublicFor(s.w().getId()).stream().map(WarehouseMedia::getThumbUrl)
                .filter(Objects::nonNull).findFirst().orElse(null);
        List<Zone> plan = s.verdicts().stream().filter(v -> v.zone().getLayoutX() != null
                        && v.zone().getLayoutY() != null && v.zone().getLengthFt() != null && v.zone().getWidthFt() != null)
                .map(v -> new Zone(v.zone().getCode(), v.zone().getLayoutX(), v.zone().getLayoutY(),
                        v.zone().getLengthFt(), v.zone().getWidthFt(), s.open(v) ? null : v.firstReason())).toList();
        return new Column(s.w().getId(), s.w().getSlug(), s.w().getName(), s.w().shortLocation(), photo,
                mine.contains(s.w().getId()), plan);
    }

    // ---- the rows ---------------------------------------------------------------

    private List<Row> cost(List<Side> sides, Need need, boolean sized) {
        List<Row> rows = new ArrayList<>();
        if (sized) {
            List<BigDecimal> totals = sides.stream()
                    .map(s -> s.cheapest().map(ZoneAllocation::estimatedPrice).orElse(null)).toList();
            rows.add(row("Your stay, " + need.days() + (need.days() == 1 ? " day" : " days"), sides, s -> s.cheapest()
                    .map(v -> Cell.of("₹" + number(v.estimatedPrice())).note("Zone " + v.zone().getCode() + ", ₹"
                            + number(engine.price(v.zone(), need.area(), 30)) + " a month"))
                    .orElse(Cell.of("Cannot take it").note(s.verdicts().isEmpty() ? "No zones are on offer" : null)),
                    lowest(totals), "Lowest"));
        }
        rows.add(row("Rate per sq ft a month", sides, s -> Cell.of(ListingWords.rateRange(s.zones())),
                lowest(sides.stream().map(s -> s.zones().isEmpty() ? null
                        : least(s.zones(), WarehouseZone::getPricePerSqftMonth)).toList()), "Lowest"));
        return rows;
    }

    private List<Row> space(List<Side> sides, Need need, boolean sized) {
        List<Row> rows = new ArrayList<>();
        rows.add(row(need == null ? "Zones free for the next 30 days" : sized || need.goodsId() != null
                ? "Zones that fit" : "Zones free on your dates", sides, s -> {
            Cell c = Cell.of(s.fitting().size() + " of " + s.verdicts().size());
            // Why not, once each, when nothing at all would do.
            return s.fitting().isEmpty() && !s.verdicts().isEmpty() ? c.note(String.join(". ", s.verdicts().stream()
                    .map(ZoneAllocation::firstReason).distinct().toList()) + ".") : c;
        }));
        rows.add(row("Zone sizes", sides, s -> {
            if (s.zones().isEmpty()) {
                return Cell.of("None on offer");
            }
            String low = number(least(s.zones(), WarehouseZone::getUsableAreaSqft));
            String high = number(most(s.zones(), WarehouseZone::getUsableAreaSqft));
            return Cell.of((low.equals(high) ? low : low + " to " + high) + " sq ft");
        }));
        rows.add(row("Clear height", sides, s -> Cell.of(s.zones().stream().map(WarehouseZone::getHeightFt)
                .filter(Objects::nonNull).max(Comparator.naturalOrder()).map(h -> "Up to " + plain(h) + " ft")
                .orElse("Not stated"))));
        rows.add(row("Pallets in one zone", sides, s -> Cell.of(s.zones().stream().map(WarehouseZone::getPalletCapacity)
                .filter(Objects::nonNull).max(Comparator.naturalOrder())
                .map(p -> "Up to " + number(BigDecimal.valueOf(p))).orElse("Not stated"))));
        rows.add(row("Shortest stay", sides, s -> s.zones().isEmpty() ? Cell.of("None on offer")
                : Cell.of(days(s.zones().stream().mapToInt(WarehouseZone::getMinBookingDays)))));
        rows.add(row("Temperature control", sides, s -> climateCell(s, WarehouseZone::isTemperatureControlled)));
        rows.add(row("Humidity control", sides, s -> climateCell(s, WarehouseZone::isHumidityControlled)));
        return rows;
    }

    private static String days(IntStream each) {
        var d = each.summaryStatistics();
        return d.getMin() == d.getMax() ? d.getMin() + " days" : d.getMin() + " to " + d.getMax() + " days, by zone";
    }

    private static Cell climateCell(Side s, java.util.function.Predicate<WarehouseZone> test) {
        String said = climate(s.zones(), test);
        return Cell.of(Character.toUpperCase(said.charAt(0)) + said.substring(1));
    }

    private static List<Row> goods(List<Side> sides) {
        return ticks(sides, s -> s.w().getSupportedGoods().stream().map(GoodsCategory::getName).toList());
    }

    private static List<Row> facilities(List<Side> sides) {
        // These two are recorded for each zone, which the rows above show.
        return ticks(sides, s -> ListingWords.facilityNames(s.w()).stream()
                .filter(f -> !f.equals("Temperature control") && !f.equals("Humidity control")).toList());
    }

    private static List<Row> ticks(List<Side> sides, Function<Side, Collection<String>> names) {
        Set<String> all = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        sides.forEach(s -> all.addAll(names.apply(s)));
        return all.stream().map(name -> new Row(name, sides.stream()
                .map(s -> names.apply(s).contains(name))
                .map(has -> new Cell(has ? "Yes" : "Not listed", null, null, has)).toList())).toList();
    }

    private static List<Row> trust(List<Side> sides) {
        List<BigDecimal> low = sides.stream().map(s -> s.w().getRatingCount() == 0 ? null
                : s.w().getRatingAverage().negate()).toList();
        return List.of(
                row("Rating", sides, s -> {
                    String said = ListingWords.rating(s.w());
                    return Cell.of(Character.toUpperCase(said.charAt(0)) + said.substring(1));
                }, lowest(low), "Highest"),
                row("Documents reviewed", sides, s -> Cell.of(day(s.w().getVerifiedAt()))));
    }

    private static String day(Instant at) {
        return at == null ? "Date not recorded" : DAY.withZone(ZoneId.systemDefault()).format(at);
    }

    // ---- putting rows together --------------------------------------------------

    private static Row row(String label, List<Side> sides, Function<Side, Cell> f) {
        return row(label, sides, f, -1, null);
    }

    private static Row row(String label, List<Side> sides, Function<Side, Cell> f, int best, String tag) {
        return new Row(label, IntStream.range(0, sides.size())
                .mapToObj(i -> i == best ? f.apply(sides.get(i)).best(tag) : f.apply(sides.get(i))).toList());
    }

    /** Where the one lowest value is, or -1 when two share it or there is nothing to compare it with. */
    static int lowest(List<BigDecimal> values) {
        List<BigDecimal> known = values.stream().filter(Objects::nonNull)
                .map(v -> v.setScale(2, RoundingMode.HALF_UP)).sorted().toList();
        if (known.size() < 2 || known.get(0).equals(known.get(1))) {
            return -1;
        }
        return IntStream.range(0, values.size()).filter(i -> values.get(i) != null
                && values.get(i).setScale(2, RoundingMode.HALF_UP).equals(known.get(0))).findFirst().orElse(-1);
    }

    private static BigDecimal extent(List<Column> columns, Function<Zone, BigDecimal> at, Function<Zone, BigDecimal> size) {
        return columns.stream().flatMap(c -> c.plan().stream()).map(z -> at.apply(z).add(size.apply(z)))
                .max(Comparator.naturalOrder()).orElse(BigDecimal.valueOf(100));
    }
}
