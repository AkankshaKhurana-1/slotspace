package dev.slotspace.web.controller;

import dev.slotspace.dto.response.BookingCardView;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.NotificationService;
import dev.slotspace.service.OwnerDashboardService;
import dev.slotspace.service.booking.BookingViewAssembler;
import dev.slotspace.support.ValidationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.List;

/** The owner's own area. */
@Controller
public class OwnerDashboardController {

    private final OwnerDashboardService dashboard;
    private final BookingViewAssembler views;
    private final NotificationService notifications;

    public OwnerDashboardController(OwnerDashboardService dashboard, BookingViewAssembler views,
                                    NotificationService notifications) {
        this.dashboard = dashboard;
        this.views = views;
        this.notifications = notifications;
    }

    @GetMapping("/owner")
    public String dashboard(Model model) {
        AppUser me = require();
        OwnerDashboardService.Summary s = dashboard.summary(me.getId());
        List<BookingCardView> recent =
                views.recentForOwner(me.getId(), PageRequest.of(0, 6), me.getRole());

        model.addAttribute("s", s);
        model.addAttribute("bookings", recent);
        model.addAttribute("requests", recent.stream().filter(b -> b.canApprove()).toList());
        model.addAttribute("notifications", notifications.recent(me.getId()));
        return "owner/dashboard";
    }

    @GetMapping("/owner/warehouses")
    public String warehouses(Model model) {
        AppUser me = require();
        model.addAttribute("s", dashboard.summary(me.getId()));
        return "owner/warehouses";
    }

    private AppUser require() {
        return CurrentUser.get().orElseThrow(
                () -> new ValidationException("Sign in to manage your warehouses."));
    }
}
