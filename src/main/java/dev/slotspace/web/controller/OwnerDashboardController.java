package dev.slotspace.web.controller;

import dev.slotspace.dto.response.BookingCardView;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.NotificationService;
import dev.slotspace.service.OwnerAnalyticsService;
import dev.slotspace.service.OwnerDashboardService;
import dev.slotspace.service.booking.BookingViewAssembler;
import dev.slotspace.service.payment.PayoutService;
import dev.slotspace.support.ValidationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/** The owner's own area. */
@Controller
public class OwnerDashboardController {

    private static final List<Integer> PERIODS = List.of(3, 6, 12, 24);

    private final OwnerDashboardService dashboard;
    private final OwnerAnalyticsService analytics;
    private final PayoutService payouts;
    private final BookingViewAssembler views;
    private final NotificationService notifications;

    public OwnerDashboardController(OwnerDashboardService dashboard, OwnerAnalyticsService analytics,
                                    BookingViewAssembler views, PayoutService payouts,
                                    NotificationService notifications) {
        this.dashboard = dashboard;
        this.analytics = analytics;
        this.payouts = payouts;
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

    /** What the owner has earned, and what has been sent to them. */
    @GetMapping("/owner/earnings")
    public String earnings(Model model) {
        model.addAttribute("s", payouts.statement(require().getId()));
        return "owner/earnings";
    }

    /** How the owner's zones are doing, over a period and for one warehouse or all. */
    @GetMapping("/owner/analytics")
    public String analytics(@RequestParam(defaultValue = "6") int months,
                            @RequestParam(required = false) Long warehouse, Model model) {
        int period = PERIODS.contains(months) ? months : 6;
        model.addAttribute("r", analytics.report(require().getId(), warehouse, period));
        model.addAttribute("period", period);
        model.addAttribute("periods", PERIODS);
        return "owner/analytics";
    }

    private AppUser require() {
        return CurrentUser.get().orElseThrow(
                () -> new ValidationException("Sign in to manage your warehouses."));
    }
}
