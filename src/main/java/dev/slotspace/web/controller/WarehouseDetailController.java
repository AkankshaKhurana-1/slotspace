package dev.slotspace.web.controller;

import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.Role;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.slotspace.dto.response.WarehouseDetailView;
import dev.slotspace.dto.response.ZoneView;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.AvailabilityService;
import dev.slotspace.service.SavedWarehouseService;
import dev.slotspace.service.WarehouseDetailAssembler;
import dev.slotspace.service.feedback.ReviewService;
import dev.slotspace.service.allocation.AllocationRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** The public page for one warehouse, with its zones. */
@Controller
public class WarehouseDetailController {

    private final WarehouseDetailAssembler assembler;
    private final BookingRepository bookings;
    private final ObjectMapper json;
    private final ReviewService reviews;
    private final SavedWarehouseService saved;
    private final AvailabilityService availability;

    public WarehouseDetailController(WarehouseDetailAssembler assembler, BookingRepository bookings,
                                     ObjectMapper json, ReviewService reviews,
                                     SavedWarehouseService saved, AvailabilityService availability) {
        this.availability = availability;
        this.saved = saved;
        this.assembler = assembler;
        this.bookings = bookings;
        this.json = json;
        this.reviews = reviews;
    }

    @GetMapping("/warehouses/{slug}")
    public String detail(@PathVariable String slug,
                         @RequestParam(required = false) BigDecimal area,
                         @RequestParam(required = false)
                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                         @RequestParam(required = false)
                         @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                         @RequestParam(required = false) Long goods,
                         @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
                         Model model) {

        // A verdict per zone needs all three. With any of them missing the page
        // shows the zones as they stand rather than guessing what is wanted.
        AllocationRequest request = null;
        if (area != null && area.signum() > 0 && from != null && to != null && !to.isBefore(from)) {
            request = new AllocationRequest(area, from, to, goods, null, Set.of(), false, null);
        }

        Optional<AppUser> me = CurrentUser.get();
        boolean staff = me.map(u -> u.getRole() == Role.ADMIN || assembler.isOwnedBy(slug, u.getId())).orElse(false);
        boolean hasBooking = me.map(u -> bookings.existsByCustomerIdAndWarehouseIdAndStatus(
                u.getId(), warehouseIdFor(slug), BookingStatus.CONFIRMED)).orElse(false);

        WarehouseDetailView view = assembler.assemble(slug, request, hasBooking, staff);

        model.addAttribute("w", view);
        model.addAttribute("cal", availability.calendar(view.id(),
                month != null || request == null ? month : YearMonth.from(from), false));
        model.addAttribute("reviews", reviews.published(view.id()));
        model.addAttribute("hasRequest", request != null);
        model.addAttribute("reqArea", area);
        model.addAttribute("reqFrom", from);
        model.addAttribute("reqTo", to);
        model.addAttribute("reqGoods", goods);
        model.addAttribute("signedIn", me.isPresent());
        model.addAttribute("isSaved", me.map(u -> saved.isSaved(u.getId(), view.id())).orElse(false));
        model.addAttribute("zonesJson", zonesJson(view));
        return "public/warehouse-detail";
    }

    /** The zones as JSON, for the 3D view and the selection panel. */
    private String zonesJson(WarehouseDetailView view) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ZoneView z : view.zones()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", z.id());
            m.put("code", z.code());
            m.put("name", z.name());
            m.put("x", z.layoutX());
            m.put("y", z.layoutY());
            m.put("length", z.lengthFt());
            m.put("width", z.widthFt());
            m.put("height", z.heightFt());
            m.put("area", z.usableAreaSqft());
            m.put("pallets", z.palletCapacity());
            m.put("access", z.accessPath());
            m.put("price", z.pricePerSqftMonth());
            m.put("minDays", z.minBookingDays());
            m.put("goods", z.allowedGoods());
            m.put("state", z.state());
            m.put("stateLabel", z.stateLabel());
            m.put("reasons", z.reasons());
            m.put("estimatedPrice", z.estimatedPrice());
            m.put("utilisation", z.utilisationPct());
            m.put("monthly", z.monthlyPrice());
            m.put("dimensions", z.dimensions());
            out.add(m);
        }
        try {
            return json.writeValueAsString(out);
        } catch (JsonProcessingException e) {
            return "[]";
        }
    }

    /** Resolves the slug once so the booking check can run before assembly. */
    private Long warehouseIdFor(String slug) {
        return assembler.idForSlug(slug);
    }
}
