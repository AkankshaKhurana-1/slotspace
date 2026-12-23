package dev.slotspace.web.controller;

import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.dto.request.WarehouseForm;
import dev.slotspace.dto.request.ZoneForm;
import dev.slotspace.domain.enums.AccessPath;
import dev.slotspace.domain.enums.WarehouseType;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.repository.FacilityRepository;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.AvailabilityService;
import dev.slotspace.service.OwnerWarehouseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.slotspace.dto.response.WarehouseDetailView;
import dev.slotspace.dto.response.ZoneView;
import dev.slotspace.service.WarehouseDetailAssembler;
import dev.slotspace.service.media.WarehouseFileService;
import dev.slotspace.support.ValidationException;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/** The owner's warehouse and zone editor. */
@Controller
@RequestMapping("/owner/warehouses")
public class OwnerWarehouseController {

    private final OwnerWarehouseService service;
    private final WarehouseDetailAssembler detail;
    private final FacilityRepository facilities;
    private final GoodsCategoryRepository goods;
    private final ObjectMapper json;
    private final AvailabilityService availability;
    private final WarehouseFileService files;

    public OwnerWarehouseController(OwnerWarehouseService service, WarehouseDetailAssembler detail,
                                    FacilityRepository facilities, GoodsCategoryRepository goods,
                                    ObjectMapper json, AvailabilityService availability,
                                    WarehouseFileService files) {
        this.availability = availability;
        this.files = files;
        this.service = service;
        this.detail = detail;
        this.facilities = facilities;
        this.goods = goods;
        this.json = json;
    }

    // ---- warehouse form ------------------------------------------------

    @GetMapping("/new")
    public String createForm(Model model) {
        require();
        model.addAttribute("form", new WarehouseForm());
        model.addAttribute("isNew", true);
        reference(model);
        return "owner/warehouse-form";
    }

    @GetMapping("/{warehouseId}/edit")
    public String editForm(@PathVariable Long warehouseId, Model model) {
        AppUser me = require();
        model.addAttribute("form", service.formFor(warehouseId, me.getId()));
        model.addAttribute("isNew", false);
        reference(model);
        return "owner/warehouse-form";
    }

    @PostMapping("/save")
    public String save(@Valid @ModelAttribute("form") WarehouseForm form,
                       BindingResult binding, Model model, RedirectAttributes redirect) {
        AppUser me = require();
        if (binding.hasErrors()) {
            model.addAttribute("isNew", form.getId() == null);
            reference(model);
            return "owner/warehouse-form";
        }
        Warehouse saved = form.getId() == null
                ? service.create(form, me.getId())
                : service.update(form, me.getId());

        redirect.addFlashAttribute("flashOk", form.getId() == null
                ? "Saved as a draft. Add your zones next."
                : "Listing updated.");
        return "redirect:/owner/warehouses/" + saved.getId() + "/zones";
    }

    // ---- zones -----------------------------------------------------------

    @GetMapping("/{warehouseId}/zones")
    public String zones(@PathVariable Long warehouseId, Model model) {
        AppUser me = require();
        Warehouse w = service.owned(warehouseId, me.getId());
        WarehouseDetailView view = detail.assemble(w.getSlug(), null, true, true);
        model.addAttribute("w", view);
        model.addAttribute("zonesJson", zonesJson(view));
        model.addAttribute("warehouseId", warehouseId);
        reviewState(w, model);
        model.addAttribute("form", blankZone());
        reference(model);
        return "owner/zones";
    }

    @GetMapping("/{warehouseId}/zones/{zoneId}/edit")
    public String editZone(@PathVariable Long warehouseId, @PathVariable Long zoneId, Model model) {
        AppUser me = require();
        Warehouse w = service.owned(warehouseId, me.getId());
        WarehouseDetailView view = detail.assemble(w.getSlug(), null, true, true);
        model.addAttribute("w", view);
        model.addAttribute("zonesJson", zonesJson(view));
        model.addAttribute("warehouseId", warehouseId);
        reviewState(w, model);
        model.addAttribute("form", service.zoneFormFor(zoneId, me.getId()));
        reference(model);
        return "owner/zones";
    }

    @PostMapping("/{warehouseId}/zones")
    public String saveZone(@PathVariable Long warehouseId,
                           @Valid @ModelAttribute("form") ZoneForm form,
                           BindingResult binding, Model model, RedirectAttributes redirect) {
        AppUser me = require();
        if (!binding.hasErrors()) {
            try {
                WarehouseZone z = service.saveZone(warehouseId, form, me.getId());
                redirect.addFlashAttribute("flashOk", "Zone " + z.getCode() + " saved.");
                return "redirect:/owner/warehouses/" + warehouseId + "/zones";
            } catch (ValidationException e) {
                binding.addError(new FieldError("form", "code", e.getMessage()));
            }
        }
        Warehouse w = service.owned(warehouseId, me.getId());
        WarehouseDetailView view = detail.assemble(w.getSlug(), null, true, true);
        model.addAttribute("w", view);
        model.addAttribute("zonesJson", zonesJson(view));
        model.addAttribute("warehouseId", warehouseId);
        reviewState(w, model);
        reference(model);
        return "owner/zones";
    }

    @PostMapping("/{warehouseId}/zones/{zoneId}/delete")
    public String deleteZone(@PathVariable Long warehouseId, @PathVariable Long zoneId,
                             RedirectAttributes redirect) {
        AppUser me = require();
        try {
            service.deleteZone(zoneId, me.getId());
            redirect.addFlashAttribute("flashOk", "Zone removed.");
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
        }
        return "redirect:/owner/warehouses/" + warehouseId + "/zones";
    }

    /** The layout editor posts every zone's position at once. */
    @PostMapping("/{warehouseId}/layout")
    public String saveLayout(@PathVariable Long warehouseId,
                             @RequestParam Map<String, String> params,
                             RedirectAttributes redirect) {
        AppUser me = require();
        Map<Long, BigDecimal[]> positions = new HashMap<>();
        params.forEach((key, value) -> {
            if (!key.startsWith("x_")) return;
            Long zoneId = Long.valueOf(key.substring(2));
            String y = params.get("y_" + zoneId);
            if (y == null) return;
            positions.put(zoneId, new BigDecimal[]{ new BigDecimal(value), new BigDecimal(y) });
        });
        service.saveLayout(warehouseId, me.getId(), positions);
        redirect.addFlashAttribute("flashOk", "Floor plan saved.");
        return "redirect:/owner/warehouses/" + warehouseId + "/zones";
    }

    @PostMapping("/{warehouseId}/submit")
    public String submit(@PathVariable Long warehouseId, RedirectAttributes redirect) {
        AppUser me = require();
        try {
            service.submitForVerification(warehouseId, me.getId());
            redirect.addFlashAttribute("flashOk",
                    "Submitted. An administrator will review the listing, and may contact you for evidence.");
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
        }
        return "redirect:/owner/warehouses/" + warehouseId + "/zones";
    }

    @PostMapping("/{warehouseId}/pause")
    public String pause(@PathVariable Long warehouseId, RedirectAttributes redirect) {
        return attempt("/owner/warehouses/" + warehouseId + "/zones", redirect, () -> {
            service.pause(warehouseId, require().getId());
            return "Paused. Customers can no longer find or book this warehouse. Bookings already made stand.";
        });
    }

    @PostMapping("/{warehouseId}/resume")
    public String resume(@PathVariable Long warehouseId, RedirectAttributes redirect) {
        return attempt("/owner/warehouses/" + warehouseId + "/zones", redirect, () -> {
            service.resume(warehouseId, require().getId());
            return "Back on sale.";
        });
    }

    @PostMapping("/{warehouseId}/delete")
    public String delete(@PathVariable Long warehouseId, RedirectAttributes redirect) {
        try {
            OwnerWarehouseService.LeftOver gone = service.delete(warehouseId, require().getId());
            files.discardAll(gone.photos(), gone.documents());
            redirect.addFlashAttribute("flashOk", "The listing and its files have been deleted.");
            return "redirect:/owner/warehouses";
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
            return "redirect:/owner/warehouses/" + warehouseId + "/zones";
        }
    }

    // ---- availability -------------------------------------------------------

    @GetMapping("/{warehouseId}/availability")
    public String availability(@PathVariable Long warehouseId,
                               @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month, Model model) {
        Long me = require().getId();
        Warehouse w = service.owned(warehouseId, me);
        model.addAttribute("name", w.getName());
        model.addAttribute("warehouseId", warehouseId);
        model.addAttribute("cal", availability.calendar(warehouseId, month, true));
        model.addAttribute("zones", availability.zonesOf(warehouseId, me));
        model.addAttribute("closures", availability.closures(warehouseId, me));
        model.addAttribute("today", LocalDate.now());
        return "owner/availability";
    }

    @PostMapping("/{warehouseId}/availability")
    public String close(@PathVariable Long warehouseId, @RequestParam(required = false) Long zone,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                        @RequestParam(defaultValue = "") String reason, RedirectAttributes redirect) {
        redirect.addFlashAttribute("draft", new String[] {zone == null ? "" : zone.toString(),
                from == null ? "" : from.toString(), to == null ? "" : to.toString(), reason});
        return attempt("/owner/warehouses/" + warehouseId + "/availability"
                + (from == null ? "" : "?month=" + YearMonth.from(from)), redirect, () -> {
            AvailabilityService.Closed done = availability.close(warehouseId, require().getId(), zone, from, to, reason);
            redirect.getFlashAttributes().remove("draft");
            return (done.zones() == 1 ? "Closed." : "All " + done.zones() + " zones closed.")
                    + (done.requests() == 0 ? "" : done.requests() == 1
                            ? " One waiting request falls on these dates and can no longer be accepted."
                            : " " + done.requests() + " waiting requests fall on these dates and can no longer be accepted.");
        });
    }

    @PostMapping("/{warehouseId}/availability/{closureId}/reopen")
    public String reopen(@PathVariable Long warehouseId, @PathVariable Long closureId, RedirectAttributes redirect) {
        return attempt("/owner/warehouses/" + warehouseId + "/availability", redirect, () -> {
            availability.reopen(warehouseId, require().getId(), closureId);
            return "Open again.";
        });
    }

    private static String attempt(String back, RedirectAttributes redirect, Supplier<String> action) {
        try {
            redirect.addFlashAttribute("flashOk", action.get());
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
        }
        return "redirect:" + back;
    }

    // ---- shared -----------------------------------------------------------

    private ZoneForm blankZone() {
        return new ZoneForm();
    }

    /** The zones as JSON, for the 3D preview. */
    private String zonesJson(WarehouseDetailView view) {
        java.util.List<java.util.Map<String, Object>> out = new java.util.ArrayList<>();
        for (ZoneView z : view.zones()) {
            java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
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
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return "[]";
        }
    }

    /** Where the listing stands, and what the administrator said about it. */
    private void reviewState(Warehouse w, Model model) {
        model.addAttribute("warehouseStatus", w.getStatus().name());
        model.addAttribute("warehouseStatusLabel", w.getStatus().label());
        model.addAttribute("warehouseTone", w.getStatus().tone());
        model.addAttribute("reviewNote", w.getVerificationNotes());
        model.addAttribute("paused", w.isPausedByOwner());
    }

    private void reference(Model model) {
        model.addAttribute("allFacilities", facilities.findByActiveTrueOrderByGroupingAscNameAsc());
        model.addAttribute("allGoods", goods.findByActiveTrueOrderByNameAsc());
        model.addAttribute("warehouseTypes", WarehouseType.values());
        model.addAttribute("accessPaths", AccessPath.values());
        model.addAttribute("zoneStatuses", ZoneStatus.values());
    }

    private AppUser require() {
        return CurrentUser.get().orElseThrow(
                () -> new ValidationException("Sign in to manage your warehouses."));
    }
}
