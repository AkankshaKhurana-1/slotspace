package dev.slotspace.web.controller;

import dev.slotspace.dto.response.BookingCardView;
import dev.slotspace.service.SavedWarehouseService;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.NotificationService;
import dev.slotspace.service.SearchHistoryService;
import dev.slotspace.service.WarehouseCardAssembler;
import dev.slotspace.service.booking.BookingService;
import dev.slotspace.service.booking.BookingViewAssembler;
import dev.slotspace.support.ValidationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

/** The customer's own area: bookings at a glance, saved warehouses, searches. */
@Controller
public class CustomerDashboardController {

    private final BookingService bookings;
    private final BookingViewAssembler views;
    private final SavedWarehouseService saved;
    private final WarehouseCardAssembler cards;
    private final NotificationService notifications;
    private final SearchHistoryService searches;

    public CustomerDashboardController(BookingService bookings, BookingViewAssembler views,
                                       SavedWarehouseService saved, WarehouseCardAssembler cards,
                                       NotificationService notifications, SearchHistoryService searches) {
        this.bookings = bookings;
        this.views = views;
        this.saved = saved;
        this.cards = cards;
        this.notifications = notifications;
        this.searches = searches;
    }

    @GetMapping("/dashboard")
    public String dashboard(Model model) {
        AppUser me = require();

        List<BookingCardView> cardViews =
                views.recentForCustomer(me.getId(), PageRequest.of(0, 5), me.getRole());

        model.addAttribute("bookings", cardViews);
        model.addAttribute("activeCount", cardViews.stream().filter(BookingCardView::active).count());
        model.addAttribute("finishedCount", cardViews.stream().filter(BookingCardView::finished).count());
        model.addAttribute("savedCount", saved.count(me.getId()));
        model.addAttribute("notifications", notifications.recent(me.getId()));
        model.addAttribute("unread", notifications.unreadCount(me.getId()));
        model.addAttribute("searches", searches.recent(me.getId()));
        return "customer/dashboard";
    }

    @GetMapping("/saved")
    public String savedList(Model model) {
        AppUser me = require();
        model.addAttribute("warehouses", cards.cards(saved.list(me.getId()), me.getId()));
        return "customer/saved";
    }

    /** Toggling a save returns to where the visitor was. */
    @PostMapping("/saved/{warehouseId}")
    public String toggleSaved(@PathVariable Long warehouseId,
                              @RequestHeader(value = "Referer", required = false) String referer,
                              RedirectAttributes redirect) {
        AppUser me = require();
        boolean nowSaved = saved.toggle(me.getId(), warehouseId);
        redirect.addFlashAttribute("flashOk",
                nowSaved ? "Added to your saved warehouses." : "Removed from your saved warehouses.");
        return "redirect:" + (referer != null && referer.startsWith("/") ? referer : "/saved");
    }

    private AppUser require() {
        return CurrentUser.get().orElseThrow(
                () -> new ValidationException("Sign in to see your dashboard."));
    }
}
