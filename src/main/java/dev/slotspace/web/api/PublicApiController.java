package dev.slotspace.web.api;

import dev.slotspace.dto.request.WarehouseSearchFilter;
import dev.slotspace.dto.response.WarehouseDetailView;
import dev.slotspace.dto.response.WarehouseSearchRow;
import dev.slotspace.dto.response.ZoneView;
import dev.slotspace.repository.FacilityRepository;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.repository.search.WarehouseSearchDao;
import dev.slotspace.service.WarehouseDetailAssembler;
import dev.slotspace.service.allocation.AllocationRequest;
import dev.slotspace.support.ValidationException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What any visitor can already read on the site, as JSON. It changes nothing and needs no key. */
@RestController
@RequestMapping("/api/public")
@Tag(name = "Listings", description = "Live listings and the zones in them. Read only, no key, 120 requests a minute.")
public class PublicApiController {

    private static final int PAGE_SIZE = 20;

    public record Listings(long total, int page, int pages, List<Listing> results) {}

    /** The figures describe the zones that match the search, not the whole building. */
    public record Listing(String slug, String name, String city, String state, String locality, String type,
                          BigDecimal latitude, BigDecimal longitude,
                          @Schema(description = "True when the position is the area's, not the building's") boolean approximateLocation,
                          BigDecimal rating, int reviews, int matchingZones, BigDecimal smallestZoneSqft, BigDecimal largestZoneSqft,
                          @Schema(description = "Indian rupees") BigDecimal lowestPricePerSqftMonth, Double distanceKm, String page) {}

    public record Warehouse(String slug, String name, String description, String type, String owner, String locality,
                            String city, String state, BigDecimal latitude, BigDecimal longitude, boolean approximateLocation,
                            BigDecimal usableAreaSqft, BigDecimal rating, int reviews, List<String> facilities,
                            List<String> goods, List<String> photos, List<Zone> zones, String page) {}

    public record Zone(String code, String name, BigDecimal lengthFt, BigDecimal widthFt, BigDecimal heightFt,
                       BigDecimal usableAreaSqft, Integer palletCapacity, int floor, String access, List<String> goods,
                       @Schema(description = "Indian rupees") BigDecimal pricePerSqftMonth, int minimumDays,
                       @Schema(description = "AVAILABLE, HELD, PENDING, UNAVAILABLE or INACTIVE. For the dates and area asked about, when given.") String state,
                       @Schema(description = "Why it does not suit, when it does not") List<String> reasons,
                       @Schema(description = "Indian rupees for the whole stay, when an area and dates are given") BigDecimal estimatedPrice) {}

    public record Named(Long id, String name) {}

    public record Catalogue(List<Named> goods, List<Named> facilities) {}

    private final WarehouseSearchDao search;
    private final WarehouseDetailAssembler details;
    private final GoodsCategoryRepository goods;
    private final FacilityRepository facilities;

    public PublicApiController(WarehouseSearchDao search, WarehouseDetailAssembler details, GoodsCategoryRepository goods,
                               FacilityRepository facilities) {
        this.search = search;
        this.details = details;
        this.goods = goods;
        this.facilities = facilities;
    }

    @Operation(summary = "Search live listings", description = "The same filters as the Explore page. Every one is optional.")
    @ApiResponse(responseCode = "200", description = "One page of listings")
    @GetMapping("/warehouses")
    public Listings warehouses(@ParameterObject @ModelAttribute WarehouseSearchFilter filter) {
        WarehouseSearchDao.Page found = search.search(filter, PAGE_SIZE);
        return new Listings(found.total(), Math.max(0, filter.getPage()), (int) Math.ceil(found.total() / (double) PAGE_SIZE),
                found.rows().stream().map(PublicApiController::listing).toList());
    }

    @Operation(summary = "One listing and its zones", description = "Give an area and both dates to have each zone judged "
            + "for that stay, with a price or the reasons against it. The street address is never included.")
    @ApiResponse(responseCode = "200", description = "The listing")
    @ApiResponse(responseCode = "404", description = "No live listing has this address")
    @GetMapping("/warehouses/{slug}")
    public Warehouse warehouse(@PathVariable String slug,
                               @Parameter(description = "Square feet needed") @RequestParam(required = false) BigDecimal area,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                               @Parameter(description = "An id from the catalogue") @RequestParam(required = false) Long goods) {
        AllocationRequest request = null;
        if (area != null || from != null || to != null) {
            if (area == null || from == null || to == null || area.signum() <= 0 || to.isBefore(from)) {
                throw new ValidationException("Give an area above zero and both dates, first day first.");
            }
            request = new AllocationRequest(area, from, to, goods, null, Set.of(), false, null);
        }
        WarehouseDetailView w = details.assemble(slug, request, false, false);
        return new Warehouse(w.slug(), w.name(), w.description(), w.warehouseType(), w.ownerCompany(), w.locality(), w.city(),
                w.state(), w.latitude(), w.longitude(), w.approximateLocation(), w.usableAreaSqft(), w.ratingAverage(),
                w.ratingCount(), java.util.stream.Stream.concat(w.facilities().stream(), w.securityFacilities().stream()).toList(),
                w.supportedGoods(), w.photos().stream().map(WarehouseDetailView.Photo::url).toList(),
                w.zones().stream().map(PublicApiController::zone).toList(), "/warehouses/" + w.slug());
    }

    @Operation(summary = "Cities with live listings, and how many each has")
    @GetMapping("/cities")
    public Map<String, Integer> cities() {
        return search.cityFacets();
    }

    @Operation(summary = "The goods and facilities that can be searched by")
    @GetMapping("/catalogue")
    public Catalogue catalogue() {
        return new Catalogue(goods.findByActiveTrueOrderByNameAsc().stream().map(g -> new Named(g.getId(), g.getName())).toList(),
                facilities.findByActiveTrueOrderByGroupingAscNameAsc().stream().map(f -> new Named(f.getId(), f.getName())).toList());
    }

    private static Listing listing(WarehouseSearchRow r) {
        return new Listing(r.slug(), r.name(), r.city(), r.state(), r.locality(), r.warehouseType(), r.latitude(), r.longitude(),
                r.approximateLocation(), r.hasRating() ? r.ratingAverage() : null, r.ratingCount(), r.matchingZones(),
                r.smallestZoneSqft(), r.largestZoneSqft(), r.lowestPricePerSqft(), r.distanceKm(), "/warehouses/" + r.slug());
    }

    private static Zone zone(ZoneView z) {
        return new Zone(z.code(), z.name(), z.lengthFt(), z.widthFt(), z.heightFt(), z.usableAreaSqft(), z.palletCapacity(),
                z.floorLevel(), z.accessPath(), z.allowedGoods(), z.pricePerSqftMonth(), z.minBookingDays(), z.state(),
                z.reasons(), z.estimatedPrice());
    }
}
