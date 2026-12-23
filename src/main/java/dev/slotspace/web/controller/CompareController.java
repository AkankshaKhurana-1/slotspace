package dev.slotspace.web.controller;

import dev.slotspace.domain.enums.Role;
import dev.slotspace.dto.response.WarehouseCardView;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.ComparisonService.Column;
import dev.slotspace.service.ComparisonService.Comparison;
import dev.slotspace.service.ComparisonService.Need;
import dev.slotspace.service.ComparisonService;
import dev.slotspace.service.PlatformSettings;
import dev.slotspace.service.SavedWarehouseService;
import dev.slotspace.service.WarehouseCardAssembler;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Warehouses side by side. Everything chosen is in the address, so a comparison can be shared. */
@Controller
public class CompareController {

    private static final BigDecimal LARGEST_AREA = new BigDecimal("10000000");

    private final ComparisonService comparisons;
    private final GoodsCategoryRepository goods;
    private final SavedWarehouseService saved;
    private final WarehouseCardAssembler cards;
    private final PlatformSettings settings;

    public CompareController(ComparisonService comparisons, GoodsCategoryRepository goods,
                             SavedWarehouseService saved, WarehouseCardAssembler cards, PlatformSettings settings) {
        this.comparisons = comparisons;
        this.goods = goods;
        this.saved = saved;
        this.cards = cards;
        this.settings = settings;
    }

    /** Where a link leads from one column. */
    public record Links(String open, String remove) {}

    public record Suggestion(String name, String link) {}

    /** What was typed, kept as text so that a slip is answered with a sentence and not an error page. */
    private record Typed(String area, String from, String to, String goods) {
        UriComponentsBuilder on(UriComponentsBuilder uri) {
            uri.queryParamIfPresent("area", some(area)).queryParamIfPresent("from", some(from))
                    .queryParamIfPresent("to", some(to)).queryParamIfPresent("goods", some(goods));
            return uri;
        }

        private static Optional<String> some(String v) {
            return Optional.ofNullable(v).map(String::trim).filter(x -> !x.isEmpty());
        }
    }

    @GetMapping("/compare")
    public String compare(@RequestParam(name = "w", required = false) List<String> w,
                          @RequestParam(required = false) String area, @RequestParam(required = false) String from,
                          @RequestParam(required = false) String to, @RequestParam(name = "goods", required = false) String kind,
                          @RequestParam(defaultValue = "false") String differences, Model model) {
        Typed typed = new Typed(area, from, to, kind);
        List<String> problems = new ArrayList<>();
        Need need = read(typed, problems);
        boolean onlyDifferences = "true".equals(differences);
        Optional<AppUser> me = CurrentUser.get();
        Long customer = me.filter(u -> u.getRole() == Role.CUSTOMER).map(AppUser::getId).orElse(null);

        List<String> asked = w == null ? List.of() : w;
        Comparison c = comparisons.compare(asked, need, customer);
        List<String> shown = c.columns().stream().map(Column::slug).toList();

        model.addAttribute("c", c);
        model.addAttribute("need", need);
        model.addAttribute("typed", typed);
        model.addAttribute("problems", problems);
        model.addAttribute("tooMany", asked.stream().distinct().count() > ComparisonService.MOST);
        model.addAttribute("most", ComparisonService.MOST);
        model.addAttribute("onlyDifferences", onlyDifferences && shown.size() > 1);
        model.addAttribute("same", c.groups().stream().flatMap(g -> g.rows().stream()).filter(r -> !r.differs()).count());
        model.addAttribute("here", address(shown, typed, onlyDifferences));
        model.addAttribute("toggle", address(shown, typed, !onlyDifferences));
        model.addAttribute("links", c.columns().stream().map(col -> new Links(open(col.slug(), need),
                address(shown.stream().filter(s -> !s.equals(col.slug())).toList(), typed, onlyDifferences))).toList());
        model.addAttribute("allGoods", goods.findByActiveTrueOrderByNameAsc());
        model.addAttribute("canSave", customer != null);
        model.addAttribute("suggestions", customer == null || shown.size() >= ComparisonService.MOST ? List.of()
                : cards.cards(saved.list(customer), customer).stream()
                        .filter(v -> v.verified() && !shown.contains(v.slug())).limit(6)
                        .map(v -> suggestion(v, shown, typed, onlyDifferences)).toList());
        return "public/compare";
    }

    private static Suggestion suggestion(WarehouseCardView v, List<String> shown, Typed typed, boolean onlyDifferences) {
        List<String> with = new ArrayList<>(shown);
        with.add(v.slug());
        return new Suggestion(v.name(), address(with, typed, onlyDifferences));
    }

    private Need read(Typed typed, List<String> problems) {
        BigDecimal area = null;
        LocalDate from = null;
        LocalDate to = null;
        Long goodsId = null;
        try {
            area = Typed.some(typed.area()).map(BigDecimal::new).orElse(null);
            if (area != null && (area.signum() <= 0 || area.compareTo(LARGEST_AREA) > 0)) {
                problems.add("Give the area in square feet, as a number above zero.");
            }
        } catch (NumberFormatException e) {
            problems.add("Give the area in square feet, as a number above zero.");
        }
        try {
            from = Typed.some(typed.from()).map(LocalDate::parse).orElse(null);
            to = Typed.some(typed.to()).map(LocalDate::parse).orElse(null);
        } catch (DateTimeParseException e) {
            problems.add("One of the dates could not be read.");
        }
        try {
            goodsId = Typed.some(typed.goods()).map(Long::valueOf).orElse(null);
        } catch (NumberFormatException e) {
            problems.add("Choose the goods from the list.");
        }
        if (goodsId != null && goods.findById(goodsId).isEmpty()) {
            problems.add("Choose the goods from the list.");
        }
        LocalDate today = LocalDate.now();
        if (from != null && from.isBefore(today)) {
            problems.add("The first day has already passed.");
        } else if (from == null && to != null) {
            problems.add("Give the first day as well as the last.");
        } else if (from != null && to != null && to.isBefore(from)) {
            problems.add("The last day is before the first.");
        } else if (from != null && to != null && from.plusDays(settings.maxBookingDays() - 1L).isBefore(to)) {
            problems.add("The longest stay is " + settings.maxBookingDays() + " days.");
        }
        if (!problems.isEmpty() || (area == null && from == null && goodsId == null)) {
            return null;
        }
        LocalDate start = from == null ? today : from;
        return new Need(area, start, to == null ? start.plusDays(29) : to, goodsId);
    }

    private static String address(List<String> slugs, Typed typed, boolean onlyDifferences) {
        UriComponentsBuilder uri = UriComponentsBuilder.fromPath("/compare");
        slugs.forEach(s -> uri.queryParam("w", s));
        typed.on(uri);
        if (onlyDifferences) {
            uri.queryParam("differences", "true");
        }
        return uri.encode().build().toUriString();
    }

    /** The listing, asking it the same question. It needs an area to answer one. */
    private static String open(String slug, Need need) {
        UriComponentsBuilder uri = UriComponentsBuilder.fromPath("/warehouses/" + slug);
        if (need != null && need.area() != null) {
            uri.queryParam("area", need.area().stripTrailingZeros().toPlainString())
                    .queryParam("from", need.from()).queryParam("to", need.to());
            if (need.goodsId() != null) {
                uri.queryParam("goods", need.goodsId());
            }
            uri.fragment("zones");
        }
        return uri.encode().build().toUriString();
    }
}
