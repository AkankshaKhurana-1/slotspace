package dev.slotspace.service.assistant;

import dev.slotspace.domain.Facility;
import dev.slotspace.domain.GoodsCategory;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.dto.response.BookingCardView;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.repository.WarehouseZoneRepository;
import dev.slotspace.service.ai.ExtractedRequirement;
import dev.slotspace.service.ai.Vocabulary;
import dev.slotspace.service.allocation.AllocationRequest;
import dev.slotspace.service.allocation.RejectionReason;
import dev.slotspace.service.allocation.SpaceAllocationEngine;
import dev.slotspace.service.allocation.ZoneAllocation;
import dev.slotspace.service.assistant.Conversation.Card;
import dev.slotspace.service.assistant.Conversation.Link;
import dev.slotspace.service.assistant.Conversation.Section;
import dev.slotspace.service.assistant.Conversation.Table;
import dev.slotspace.service.assistant.Plan.Listed;
import dev.slotspace.service.booking.BookingViewAssembler;
import dev.slotspace.service.matching.MatchResult;
import dev.slotspace.service.matching.WarehouseMatch;
import dev.slotspace.service.matching.WarehouseMatcher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Writes the answers. Every figure comes from the database as the question is
 * asked, through the same allocation engine and matcher a booking goes through,
 * and every statement of policy comes from the help library.
 */
@Component
public class AnswerWriter {

    static final int SHOWN = 3;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final Set<RejectionReason> ABOUT_GOODS = EnumSet.of(RejectionReason.GOODS_NOT_SUPPORTED,
            RejectionReason.TEMPERATURE_CONTROL_MISSING, RejectionReason.HUMIDITY_CONTROL_MISSING,
            RejectionReason.HAZARDOUS_NOT_PERMITTED);

    private final WarehouseRepository warehouses;
    private final WarehouseZoneRepository zones;
    private final GoodsCategoryRepository goods;
    private final SpaceAllocationEngine engine;
    private final WarehouseMatcher matcher;
    private final BookingViewAssembler bookings;

    public AnswerWriter(WarehouseRepository warehouses, WarehouseZoneRepository zones,
                        GoodsCategoryRepository goods, SpaceAllocationEngine engine,
                        WarehouseMatcher matcher, BookingViewAssembler bookings) {
        this.warehouses = warehouses;
        this.zones = zones;
        this.goods = goods;
        this.engine = engine;
        this.matcher = matcher;
        this.bookings = bookings;
    }

    /** Everything on offer, in name order. */
    @Transactional(readOnly = true)
    public List<Listed> listed() {
        return warehouses.findByStatus(WarehouseStatus.VERIFIED, PageRequest.of(0, 500)).stream()
                .map(w -> new Listed(w.getId(), w.getSlug(), w.getName(), w.getCity(), w.getLocality()))
                .sorted(Comparator.comparing(Listed::name)).toList();
    }

    /** @param focus what the conversation is about afterwards */
    record Found(Section section, List<Listed> focus, ExtractedRequirement searched, boolean needArea) {}

    // ---- finding a warehouse ----------------------------------------------------

    @Transactional(readOnly = true)
    public Found recommend(ExtractedRequirement asked, boolean ownReading, List<Listed> listed) {
        if (asked.areaSqft() == null) {
            return new Found(Section.say("How much space do you need?",
                    "Tell me the floor area in square feet, and I can check which zones will hold your goods. "
                    + "The city, dates, goods and monthly budget help too."), List.of(), asked, true);
        }
        MatchResult r = matcher.match(asked);
        ExtractedRequirement q = r.requirement();
        List<String> text = new ArrayList<>();
        text.add("Searched for: " + describe(q) + ".");
        // A model's own remarks are not repeated: only what our code assumed.
        q.assumptions().stream().skip(ownReading ? 0 : asked.assumptions().size()).map(AnswerWriter::readableDates)
                .forEach(text::add);

        if (r.isEmpty()) {
            text.add(r.considered() == 0 ? "No warehouses are listed at the moment."
                    : "None of the " + r.considered() + " listed warehouses can take this.");
            List<Card> why = r.excluded().stream().limit(5)
                    .map(e -> new Card(e.name(), e.city(), null, List.of(e.reason() + "."), List.of())).toList();
            return new Found(new Section("Nothing fits", text, why, null,
                    List.of(new Link("Explore all warehouses", "/explore"))), List.of(), q, false);
        }
        List<WarehouseMatch> best = r.matches().stream().limit(SHOWN).toList();
        String dates = "&from=" + q.startDate() + "&to=" + q.endDate();
        List<Card> cards = best.stream().map(m -> new Card(m.name(), m.place(),
                "/warehouses/" + m.slug() + "?area=" + q.areaSqft().stripTrailingZeros().toPlainString() + dates
                        + "#zones",
                List.of("Zone " + m.zoneCode() + ", " + number(m.zoneAreaSqft()) + " sq ft, free on these dates",
                        "₹" + number(m.estimatedMonthly()) + " a month, ₹" + number(m.estimatedTotal())
                                + " for the whole stay",
                        m.headline()),
                m.caveats())).toList();
        int more = r.matches().size() - best.size();
        if (more > 0) {
            text.add("These are the best " + best.size() + " of " + r.matches().size() + " that can take it.");
        }
        List<Listed> focus = best.stream().flatMap(m -> listed.stream().filter(w -> w.id().equals(m.warehouseId())))
                .toList();
        return new Found(new Section(best.size() == 1 ? "One warehouse can take this" : "Best matches, in order",
                text, cards, null, List.of(new Link("Set more requirements in the matchmaker", "/ai-matchmaker"))), focus, q,
                false);
    }

    private static String readableDates(String text) {
        return java.util.regex.Pattern.compile("\\b\\d{4}-\\d{2}-\\d{2}\\b").matcher(text)
                .replaceAll(m -> DAY.format(LocalDate.parse(m.group())));
    }

    private String describe(ExtractedRequirement q) {
        List<String> bits = new ArrayList<>();
        bits.add(number(q.areaSqft()) + " sq ft");
        if (!q.goodsCodes().isEmpty()) {
            bits.add("for " + goodsNames(q.goodsCodes()));
        }
        bits.add(q.city() == null ? "in any city" : "in " + q.city());
        bits.add(DAY.format(q.startDate()) + " to " + DAY.format(q.endDate()));
        if (q.monthlyBudget() != null) {
            bits.add("up to ₹" + number(q.monthlyBudget()) + " a month");
        }
        if (q.minHeightFt() != null) {
            bits.add("at least " + plain(q.minHeightFt()) + " ft high");
        }
        if (q.palletCount() != null) {
            bits.add(q.palletCount() + " pallets");
        }
        Stream.concat(q.hardFacilityCodes().stream(), q.facilityCodes().stream())
                .map(c -> "CCTV".equals(c) ? c : c.replace('_', ' ').toLowerCase(Locale.ROOT)).forEach(bits::add);
        return String.join(", ", bits);
    }

    // ---- particular warehouses --------------------------------------------------

    @Transactional(readOnly = true)
    public Section compare(List<Listed> about) {
        List<Warehouse> ws = load(about);
        List<List<WarehouseZone>> zs = ws.stream().map(this::offered).toList();
        List<List<ZoneAllocation>> month = ws.stream().map(w -> verdicts(w, thisMonth(null, null))).toList();
        Set<String> shared = ws.stream().map(AnswerWriter::facilityNames)
                .reduce((a, b) -> { Set<String> s = new LinkedHashSet<>(a); s.retainAll(b); return s; }).orElse(Set.of());

        List<List<String>> rows = new ArrayList<>();
        rows.add(row("City", ws, Warehouse::getCity));
        rows.add(rowOf("Rate per sq ft a month", zs, AnswerWriter::rateRange));
        rows.add(rowOf("Zones", zs, z -> z.isEmpty() ? "None on offer" : z.size() + ", from "
                + number(least(z, WarehouseZone::getUsableAreaSqft)) + " to "
                + number(most(z, WarehouseZone::getUsableAreaSqft)) + " sq ft"));
        rows.add(rowOf("Free for the next 30 days", month, v -> v.stream().filter(ZoneAllocation::feasible).count()
                + " of " + v.stream().filter(a -> a.zone().isBookable()).count() + " zones"));
        rows.add(rowOf("Clear height", zs, z -> z.stream().map(WarehouseZone::getHeightFt)
                .filter(h -> h != null).max(Comparator.naturalOrder()).map(h -> "Up to " + plain(h) + " ft")
                .orElse("Not stated")));
        rows.add(rowOf("Temperature control", zs, z -> climate(z, WarehouseZone::isTemperatureControlled)));
        rows.add(rowOf("Humidity control", zs, z -> climate(z, WarehouseZone::isHumidityControlled)));
        rows.add(rowOf("Shortest stay", zs, z -> z.stream().mapToInt(WarehouseZone::getMinBookingDays).min()
                .stream().mapToObj(d -> d + " days").findFirst().orElse("-")));
        rows.add(row("Goods", ws, w -> joined(w.getSupportedGoods().stream().map(GoodsCategory::getName).sorted().toList())));
        rows.add(row("Facilities only here", ws, w -> joined(facilityNames(w).stream()
                .filter(f -> !shared.contains(f)).toList())));
        rows.add(row("Rating", ws, AnswerWriter::rating));

        List<String> text = shared.isEmpty() ? List.of() : List.of("All of them have: " + joined(shared) + ".");
        return new Section("Side by side", text, List.of(),
                new Table(Stream.concat(Stream.of(""), ws.stream().map(Warehouse::getName)).toList(), rows), links(ws));
    }

    /** @param about empty to look at every listed warehouse */
    @Transactional(readOnly = true)
    public Section goods(List<Listed> about, ExtractedRequirement asked) {
        List<GoodsCategory> kinds = asked.goodsCodes().stream()
                .map(goods::findByCodeIgnoreCase).flatMap(java.util.Optional::stream).toList();
        if (kinds.isEmpty()) {
            return Section.say("Which goods?", "I could not tell which kind of goods you mean. The kinds SlotSpace "
                    + "records are: " + joined(goods.findByActiveTrueOrderByNameAsc().stream()
                            .map(GoodsCategory::getName).toList()) + ".");
        }
        String what = goodsNames(asked.goodsCodes());
        boolean everywhere = about.isEmpty();
        List<Card> yes = new ArrayList<>();
        List<Card> no = new ArrayList<>();
        for (Warehouse w : everywhere ? all() : load(about)) {
            List<String> suitable = new ArrayList<>();
            Set<String> reasons = new LinkedHashSet<>();
            for (WarehouseZone z : offered(w)) {
                Set<RejectionReason> against = EnumSet.noneOf(RejectionReason.class);
                for (GoodsCategory kind : kinds) {
                    engine.evaluateZones(w, List.of(z), thisMonth(kind.getId(), null)).get(0).rejections().stream()
                            .filter(ABOUT_GOODS::contains).forEach(against::add);
                }
                if (against.isEmpty()) {
                    suitable.add(z.getCode());
                }
                against.forEach(r -> reasons.add(r.message() + "."));
            }
            (suitable.isEmpty() ? no : yes).add(new Card(w.getName(), place(w), "/warehouses/" + w.getSlug(),
                    suitable.isEmpty() ? reasons.isEmpty() ? List.of("No zones are on offer.") : List.copyOf(reasons)
                            : List.of("Yes, in " + (suitable.size() == 1 ? "zone " : "zones ") + joined(suitable) + "."),
                    List.of()));
        }
        if (everywhere && !yes.isEmpty()) {
            return new Section("Where you can store " + what, List.of(yes.size() == 1 ? "One listed warehouse takes them."
                    : yes.size() + " listed warehouses take them.", GOODS_NOTE), yes.stream().limit(5).toList(), null,
                    List.of());
        }
        String heading = yes.isEmpty() ? everywhere ? "No listed warehouse can take " + what : "No, not " + what
                : no.isEmpty() ? "Yes, " + what + " can go here" : "It depends which warehouse";
        return new Section(heading, yes.isEmpty() ? List.of() : List.of(GOODS_NOTE),
                Stream.concat(yes.stream(), no.stream()).limit(5).toList(), null, List.of());
    }

    private static final String GOODS_NOTE = "This is what each zone is set up to accept, not whether it is free. "
            + "Any licence your goods need is for you and the owner to hold.";

    /** Answers about the facilities asked for, or describes the warehouse when none were named. */
    @Transactional(readOnly = true)
    public Section facilities(List<Listed> about, ExtractedRequirement asked, Vocabulary vocabulary) {
        List<String> wanted = Stream.concat(asked.hardFacilityCodes().stream(), asked.facilityCodes().stream()).toList();
        if (about.isEmpty()) {
            List<Warehouse> have = all().stream().filter(w -> wanted.stream().allMatch(c -> has(w, c))).toList();
            String names = joined(wanted.stream().map(c -> facilityName(c, vocabulary)).toList());
            return new Section(have.isEmpty() ? "No listed warehouse has this" : "Where to find " + names,
                    List.of(have.isEmpty() ? "Not one records " + names + "."
                            : have.size() + (have.size() == 1 ? " listed warehouse records" : " listed warehouses record")
                                    + " " + names + "."),
                    have.stream().limit(5).map(w -> new Card(w.getName(), place(w), "/warehouses/" + w.getSlug(),
                            List.of(), List.of())).toList(), null, List.of());
        }
        List<Card> cards = load(about).stream().map(w -> {
            List<WarehouseZone> z = offered(w);
            List<String> lines = new ArrayList<>();
            if (wanted.isEmpty()) {
                lines.add("Facilities: " + joined(facilityNames(w)) + ".");
                lines.add("Goods: " + joined(w.getSupportedGoods().stream().map(GoodsCategory::getName).sorted().toList())
                        + ".");
                lines.add(z.isEmpty() ? "No zones are on offer." : "Zones: " + z.stream().map(v -> v.getCode() + " ("
                        + number(v.getUsableAreaSqft()) + " sq ft" + (v.getHeightFt() == null ? ""
                        : ", " + plain(v.getHeightFt()) + " ft high") + ")").collect(Collectors.joining(", ")) + ".");
                lines.add("Temperature control: " + climate(z, WarehouseZone::isTemperatureControlled) + ".");
                lines.add("Rating: " + rating(w) + ".");
            } else {
                for (String code : wanted) {
                    String name = facilityName(code, vocabulary);
                    lines.add(switch (code) {
                        case ExtractedRequirement.TEMPERATURE_CONTROL ->
                                name + ": " + climate(z, WarehouseZone::isTemperatureControlled) + ".";
                        case ExtractedRequirement.HUMIDITY_CONTROL ->
                                name + ": " + climate(z, WarehouseZone::isHumidityControlled) + ".";
                        default -> name + (has(w, code) ? ": yes." : ": not listed by the owner.");
                    });
                }
            }
            return new Card(w.getName(), place(w), "/warehouses/" + w.getSlug(), lines, List.of());
        }).toList();
        return new Section(wanted.isEmpty() ? "What is on record" : "Facilities", List.of(), cards, null, List.of());
    }

    @Transactional(readOnly = true)
    public Section availability(List<Listed> about, ExtractedRequirement asked) {
        LocalDate today = LocalDate.now();
        LocalDate from = asked.startDate() == null || asked.startDate().isBefore(today) ? today : asked.startDate();
        LocalDate to = asked.endDate() == null || asked.endDate().isBefore(from) ? from.plusDays(29) : asked.endDate();
        AllocationRequest window = new AllocationRequest(BigDecimal.ONE, from, to, null, null, Set.of(), false, null);
        List<Card> cards = load(about).stream().map(w -> {
            List<ZoneAllocation> v = verdicts(w, window).stream().filter(a -> a.zone().isBookable())
                    .sorted(Comparator.comparing(a -> a.zone().getCode())).toList();
            List<String> free = v.stream().filter(ZoneAllocation::feasible).map(a -> a.zone().getCode() + " ("
                    + number(a.zone().getUsableAreaSqft()) + " sq ft)").toList();
            List<String> lines = new ArrayList<>();
            lines.add(v.isEmpty() ? "No zones are on offer."
                    : free.isEmpty() ? "No zone is free for the whole of these dates." : "Free: " + joined(free) + ".");
            v.stream().filter(a -> !a.feasible())
                    .forEach(a -> lines.add("Zone " + a.zone().getCode() + ": " + a.firstReason() + "."));
            return new Card(w.getName(), place(w), "/warehouses/" + w.getSlug(), lines, List.of());
        }).toList();
        return new Section("Zones from " + DAY.format(from) + " to " + DAY.format(to),
                List.of((asked.startDate() == null ? "You did not give dates, so I checked the next 30 days. " : "")
                        + "Nothing is held for you until an owner accepts your request."), cards, null, List.of());
    }

    @Transactional(readOnly = true)
    public Section prices(List<Listed> about, ExtractedRequirement asked) {
        boolean quote = asked.areaSqft() != null;
        List<Card> cards = load(about.stream().limit(5).toList()).stream().map(w -> new Card(w.getName(), place(w),
                "/warehouses/" + w.getSlug(), offered(w).stream().map(z -> {
                    String line = "Zone " + z.getCode() + ": ₹" + plain(z.getPricePerSqftMonth()) + " per sq ft a month";
                    if (!quote) {
                        return line + ", ₹" + number(z.monthlyPrice()) + " a month for all " + number(z.getUsableAreaSqft())
                                + " sq ft.";
                    }
                    return line + (z.getUsableAreaSqft().compareTo(asked.areaSqft()) < 0
                            ? ", but it is smaller than " + number(asked.areaSqft()) + " sq ft."
                            : ", ₹" + number(engine.price(z, asked.areaSqft(), 30)) + " for "
                                    + number(asked.areaSqft()) + " sq ft for 30 days.");
                }).toList(), List.of())).toList();
        return new Section("What it costs", List.of("These are the owners' current rates. You see the exact total for "
                + "your dates before you send a request."), cards, null, List.of(new Link("How prices work", "/pricing")));
    }

    // ---- the customer's own bookings --------------------------------------------

    @Transactional(readOnly = true)
    public Section bookings(Long userId, Role role) {
        List<BookingCardView> mine = bookings.recentForCustomer(userId, PageRequest.of(0, 5), role);
        if (mine.isEmpty()) {
            return Section.say("You have no bookings yet").with(new Link("Find space", "/explore"));
        }
        return new Section("Your latest bookings", List.of(), mine.stream().map(b -> new Card(b.reference(),
                b.warehouseName() + ", zone " + b.zoneCode(), "/bookings/" + b.reference(),
                List.of(b.statusLabel() + ". " + DAY.format(b.startDate()) + " to " + DAY.format(b.endDate()) + ", "
                        + number(b.areaSqft()) + " sq ft, ₹" + number(b.priceTotal()) + "."), List.of())).toList(), null,
                List.of(new Link("All bookings", "/bookings")));
    }

    // ---- reading ----------------------------------------------------------------

    private List<Warehouse> all() {
        return warehouses.findByStatus(WarehouseStatus.VERIFIED, PageRequest.of(0, 200)).getContent();
    }

    /** Read again each time: a listing may have been withdrawn since it was last mentioned. */
    private List<Warehouse> load(List<Listed> about) {
        return about.stream().map(l -> warehouses.findById(l.id())).flatMap(java.util.Optional::stream)
                .filter(Warehouse::isVerified).toList();
    }

    private List<WarehouseZone> offered(Warehouse w) {
        return zones.findByWarehouseIdAndStatus(w.getId(), ZoneStatus.ACTIVE).stream()
                .sorted(Comparator.comparing(WarehouseZone::getCode)).toList();
    }

    private List<ZoneAllocation> verdicts(Warehouse w, AllocationRequest request) {
        return engine.evaluateWarehouse(w, request);
    }

    /** One square foot, so only dates and goods can rule a zone out, never size. */
    private static AllocationRequest thisMonth(Long goodsId, LocalDate from) {
        LocalDate start = from == null ? LocalDate.now() : from;
        return new AllocationRequest(BigDecimal.ONE, start, start.plusDays(29), goodsId, null, Set.of(), false, null);
    }

    private boolean has(Warehouse w, String code) {
        return switch (code) {
            case ExtractedRequirement.TEMPERATURE_CONTROL ->
                    offered(w).stream().anyMatch(WarehouseZone::isTemperatureControlled);
            case ExtractedRequirement.HUMIDITY_CONTROL ->
                    offered(w).stream().anyMatch(WarehouseZone::isHumidityControlled);
            default -> w.getFacilities().stream().anyMatch(f -> f.getCode().equalsIgnoreCase(code));
        };
    }

    private String goodsNames(Collection<String> codes) {
        return joined(codes.stream().map(goods::findByCodeIgnoreCase).flatMap(java.util.Optional::stream)
                .map(g -> g.getName().toLowerCase(Locale.ROOT)).toList());
    }

    private static String facilityName(String code, Vocabulary vocabulary) {
        return vocabulary.facilities().stream().filter(t -> t.code().equalsIgnoreCase(code))
                .map(Vocabulary.Term::name).findFirst().orElse(code);
    }

    // ---- wording ----------------------------------------------------------------

    private static Set<String> facilityNames(Warehouse w) {
        return w.getFacilities().stream().map(Facility::getName).sorted()
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** Climate belongs to a zone, not a building, so the zones are named. */
    private static String climate(List<WarehouseZone> z, java.util.function.Predicate<WarehouseZone> test) {
        List<String> with = z.stream().filter(test).map(WarehouseZone::getCode).toList();
        return with.isEmpty() ? "no zone has it" : with.size() == z.size() ? "every zone"
                : "only " + (with.size() == 1 ? "zone " : "zones ") + joined(with);
    }

    private static String rateRange(List<WarehouseZone> z) {
        if (z.isEmpty()) {
            return "-";
        }
        String low = plain(least(z, WarehouseZone::getPricePerSqftMonth));
        String high = plain(most(z, WarehouseZone::getPricePerSqftMonth));
        return low.equals(high) ? "₹" + low : "₹" + low + " to ₹" + high;
    }

    private static String rating(Warehouse w) {
        return w.getRatingCount() == 0 ? "no reviews yet" : w.getRatingAverage().setScale(1, RoundingMode.HALF_UP)
                + " out of 5 from " + w.getRatingCount() + (w.getRatingCount() == 1 ? " review" : " reviews");
    }

    private static String place(Warehouse w) {
        return w.shortLocation();
    }

    private static List<Link> links(List<Warehouse> ws) {
        return ws.stream().map(w -> new Link(w.getName(), "/warehouses/" + w.getSlug())).toList();
    }

    private static List<String> row(String label, List<Warehouse> ws, Function<Warehouse, String> f) {
        return rowOf(label, ws, f);
    }

    private static <X> List<String> rowOf(String label, List<X> items, Function<X, String> f) {
        return Stream.concat(Stream.of(label), items.stream().map(f)).toList();
    }

    private static BigDecimal least(List<WarehouseZone> z, Function<WarehouseZone, BigDecimal> f) {
        return z.stream().map(f).min(Comparator.naturalOrder()).orElse(BigDecimal.ZERO);
    }

    private static BigDecimal most(List<WarehouseZone> z, Function<WarehouseZone, BigDecimal> f) {
        return z.stream().map(f).max(Comparator.naturalOrder()).orElse(BigDecimal.ZERO);
    }

    private static String joined(Collection<String> items) {
        if (items.isEmpty()) {
            return "none recorded";
        }
        List<String> l = List.copyOf(items);
        return l.size() == 1 ? l.get(0)
                : String.join(", ", l.subList(0, l.size() - 1)) + " and " + l.get(l.size() - 1);
    }

    private static String number(BigDecimal v) {
        return java.text.NumberFormat.getNumberInstance(new Locale("en", "IN"))
                .format(v.setScale(0, RoundingMode.HALF_UP));
    }

    private static String plain(BigDecimal v) {
        BigDecimal s = v.stripTrailingZeros();
        return (s.scale() <= 0 ? s.setScale(0) : s.setScale(2, RoundingMode.HALF_UP)).toPlainString();
    }
}
