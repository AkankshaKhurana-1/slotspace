package dev.slotspace.web.controller;

import dev.slotspace.domain.Booking;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.dto.response.BookingCardView;
import dev.slotspace.dto.response.ZoneBookingView;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.repository.WarehouseZoneRepository;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.booking.BookingService;
import dev.slotspace.service.booking.BookingViewAssembler;
import dev.slotspace.service.allocation.AllocationRequest;
import dev.slotspace.service.feedback.DisputeService;
import dev.slotspace.service.feedback.ReviewService;
import dev.slotspace.service.payment.PaymentService;
import dev.slotspace.support.ValidationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/** Requesting, viewing and cancelling bookings. */
@Controller
@RequestMapping("/bookings")
public class BookingController {

    private static final int PAGE_SIZE = 10;

    private final BookingService bookings;
    private final BookingViewAssembler views;
    private final WarehouseZoneRepository zones;
    private final GoodsCategoryRepository goods;
    private final PaymentService payments;
    private final ReviewService reviews;
    private final DisputeService disputes;

    public BookingController(BookingService bookings, BookingViewAssembler views,
                             WarehouseZoneRepository zones, GoodsCategoryRepository goods,
                             PaymentService payments, ReviewService reviews, DisputeService disputes) {
        this.bookings = bookings;
        this.views = views;
        this.zones = zones;
        this.goods = goods;
        this.payments = payments;
        this.reviews = reviews;
        this.disputes = disputes;
    }

    // ---- list ---------------------------------------------------------

    @GetMapping
    public String list(@RequestParam(defaultValue = "0") int page, Model model) {
        AppUser me = require();
        var pageable = PageRequest.of(Math.max(page, 0), PAGE_SIZE);
        Page<BookingCardView> found = me.getRole() == Role.OWNER
                ? views.pageForOwner(me.getId(), pageable, me.getRole())
                : views.pageForCustomer(me.getId(), pageable, me.getRole());

        model.addAttribute("bookings", found.getContent());
        model.addAttribute("pageIndex", found.getNumber());
        model.addAttribute("pageCount", found.getTotalPages());
        model.addAttribute("asOwner", me.getRole() == Role.OWNER);
        return "booking/list";
    }

    // ---- request form -------------------------------------------------

    @GetMapping("/new")
    public String form(@RequestParam Long zoneId,
                       @RequestParam(required = false) BigDecimal area,
                       @RequestParam(required = false)
                       @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                       @RequestParam(required = false)
                       @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                       Model model) {
        require();
        // Flattened inside the service's transaction: an entity with a lazy
        // warehouse must never reach a template, because open-in-view is off.
        ZoneBookingView zone = bookings.zoneForBooking(zoneId);

        model.addAttribute("zone", zone);
        model.addAttribute("area", area);
        model.addAttribute("from", from);
        model.addAttribute("to", to);
        model.addAttribute("allGoods", goods.findByActiveTrueOrderByNameAsc());
        if (area != null && area.signum() > 0 && from != null && to != null && !to.isBefore(from)) {
            model.addAttribute("quote", bookings.quote(zoneId, area, from, to));
        }
        return "booking/new";
    }

    // ---- create -------------------------------------------------------

    @PostMapping
    public String create(@RequestParam Long zoneId,
                         @RequestParam BigDecimal area,
                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                         @RequestParam(required = false) Long goodsCategoryId,
                         @RequestParam(required = false) Integer pallets,
                         @RequestParam(required = false) String description,
                         RedirectAttributes redirect) {
        AppUser me = require();
        AllocationRequest request = new AllocationRequest(
                area, from, to, goodsCategoryId, pallets, Set.of(),
                pallets != null && pallets > 0, null);
        try {
            Booking booking = bookings.request(me.getId(), zoneId, request, description);
            redirect.addFlashAttribute("flashOk",
                    "Request " + booking.getReference() + " sent. The owner will accept or decline it.");
            return "redirect:/bookings/" + booking.getReference();
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
            return "redirect:/bookings/new?zoneId=" + zoneId
                    + "&area=" + area + "&from=" + from + "&to=" + to;
        }
    }

    // ---- one booking ---------------------------------------------------

    @GetMapping("/{reference}")
    public String detail(@PathVariable String reference, Model model) {
        AppUser me = require();
        var detail = bookings.detailFor(reference, me.getId(), me.getRole());
        model.addAttribute("b", detail.booking());
        model.addAttribute("timeline", detail.timeline());
        model.addAttribute("freeCancellation", detail.freeCancellation());
        model.addAttribute("payBy", detail.payBy());
        // What was paid is between the customer and the platform.
        model.addAttribute("payments", me.getRole() == Role.OWNER
                ? java.util.List.of() : payments.linesFor(detail.booking().id()));
        model.addAttribute("review", reviews.onBooking(detail.booking().id(), me.getId()));
        model.addAttribute("disputes", disputes.forBooking(detail.booking().id()));
        model.addAttribute("canDispute", disputes.canOpen(detail.booking().id(), me.getId()));
        return "booking/detail";
    }

    // ---- actions --------------------------------------------------------

    @PostMapping("/{id}/cancel")
    public String cancel(@PathVariable Long id, @RequestParam(required = false) String reason,
                         RedirectAttributes redirect) {
        AppUser me = require();
        try {
            Booking b = bookings.cancel(id, me.getId(), reason);
            redirect.addFlashAttribute("flashOk", "Booking " + b.getReference() + " cancelled.");
            return "redirect:/bookings/" + b.getReference();
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
            return "redirect:/bookings";
        }
    }

    @PostMapping("/{id}/approve")
    public String approve(@PathVariable Long id, @RequestParam(required = false) String note,
                          RedirectAttributes redirect) {
        AppUser me = require();
        try {
            Booking b = bookings.approve(id, me.getId(), note);
            redirect.addFlashAttribute("flashOk",
                    "Approved. The zone is now held for " + b.getReference() + ".");
            return "redirect:/bookings/" + b.getReference();
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
            return "redirect:/bookings";
        }
    }

    @PostMapping("/{id}/reject")
    public String reject(@PathVariable Long id, @RequestParam(required = false) String reason,
                         RedirectAttributes redirect) {
        AppUser me = require();
        try {
            Booking b = bookings.reject(id, me.getId(), reason);
            redirect.addFlashAttribute("flashOk", "Request " + b.getReference() + " declined.");
            return "redirect:/bookings/" + b.getReference();
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
            return "redirect:/bookings";
        }
    }

    private AppUser require() {
        return CurrentUser.get().orElseThrow(
                () -> new ValidationException("Sign in to manage bookings."));
    }
}
