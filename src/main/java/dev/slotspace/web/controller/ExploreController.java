package dev.slotspace.web.controller;

import dev.slotspace.domain.enums.AccessPath;
import dev.slotspace.domain.enums.WarehouseType;
import dev.slotspace.dto.request.WarehouseSearchFilter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.slotspace.dto.response.WarehouseSearchRow;
import dev.slotspace.repository.FacilityRepository;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.repository.WarehouseZoneRepository;
import dev.slotspace.repository.search.WarehouseSearchDao;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.SearchHistoryService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The explore page: filters, sorting, list and map. */
@Controller
public class ExploreController {

    /** Results a page. Kept modest so the map stays readable. */
    private static final int PAGE_SIZE = 9;

    private final WarehouseSearchDao search;
    private final FacilityRepository facilities;
    private final GoodsCategoryRepository goodsCategories;
    private final SearchHistoryService history;
    private final WarehouseZoneRepository zones;
    private final ObjectMapper json;

    public ExploreController(WarehouseSearchDao search, FacilityRepository facilities,
                             GoodsCategoryRepository goodsCategories, SearchHistoryService history,
                             ObjectMapper json, WarehouseZoneRepository zones) {
        this.search = search;
        this.facilities = facilities;
        this.goodsCategories = goodsCategories;
        this.history = history;
        this.json = json;
        this.zones = zones;
    }

    @GetMapping("/explore")
    public String explore(@ModelAttribute("filter") WarehouseSearchFilter filter, Model model) {

        WarehouseSearchDao.Page page = search.search(filter, PAGE_SIZE);
        List<WarehouseSearchRow> rows = page.rows();

        model.addAttribute("results", rows);
        model.addAttribute("total", page.total());
        model.addAttribute("pageSize", PAGE_SIZE);
        model.addAttribute("pageIndex", Math.max(0, filter.getPage()));
        model.addAttribute("pageCount", (int) Math.ceil(page.total() / (double) PAGE_SIZE));
        model.addAttribute("activeFilters", filter.activeCount());

        model.addAttribute("allFacilities", facilities.findByActiveTrueOrderByGroupingAscNameAsc());
        model.addAttribute("allGoods", goodsCategories.findByActiveTrueOrderByNameAsc());
        model.addAttribute("warehouseTypes", WarehouseType.values());
        model.addAttribute("accessPaths", AccessPath.values());
        model.addAttribute("cityFacets", search.cityFacets());
        model.addAttribute("sortOptions", SORTS);

        // Points for the map. Only listings with coordinates can be plotted,
        // and each carries whether its position is approximate.
        model.addAttribute("mapPointsJson", mapPoints(rows));

        // An empty result caused only by too short a stay deserves saying so,
        // rather than leaving the customer to guess which filter excluded everything.
        if (rows.isEmpty()) {
            Integer stay = filter.effectiveDurationDays();
            Integer shortest = zones.shortestMinBookingDays();
            if (stay != null && shortest != null && stay < shortest) {
                model.addAttribute("shortStayDays", stay);
                model.addAttribute("shortestMinStay", shortest);
            }
        }

        if (!filter.isEmpty()) {
            CurrentUser.id().ifPresent(id -> history.recordFilterSearch(id, filter, page.total()));
        }
        return "public/explore";
    }

    /**
     * Pins for the map, as JSON. Only what the map draws is included, so no
     * owner detail or exact address leaves the server here.
     */
    private String mapPoints(List<WarehouseSearchRow> rows) {
        List<Map<String, Object>> pts = new ArrayList<>();
        for (WarehouseSearchRow r : rows) {
            if (r.latitude() == null || r.longitude() == null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", r.name());
            m.put("slug", r.slug());
            m.put("city", r.city());
            m.put("lat", r.latitude());
            m.put("lng", r.longitude());
            m.put("zones", r.matchingZones());
            m.put("price", r.lowestPricePerSqft());
            m.put("approximate", r.approximateLocation());
            pts.add(m);
        }
        try {
            return json.writeValueAsString(pts);
        } catch (JsonProcessingException e) {
            return "[]";
        }
    }

    /** value, label — the order they appear in the control. */
    private static final List<String[]> SORTS = List.of(
            new String[]{"relevance", "Most relevant"},
            new String[]{"price_asc", "Lowest price"},
            new String[]{"price_desc", "Highest price"},
            new String[]{"area_desc", "Largest zone"},
            new String[]{"rating", "Best rated"},
            new String[]{"newest", "Newest listings"});
}
