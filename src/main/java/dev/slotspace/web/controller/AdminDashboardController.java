package dev.slotspace.web.controller;

import dev.slotspace.service.AdminDashboardService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.LocalDate;
import java.util.List;

/** The administrator's front page and the audit log. */
@Controller
@RequestMapping("/admin")
public class AdminDashboardController {

    private static final List<Integer> PERIODS = List.of(3, 6, 12, 24);

    private final AdminDashboardService dashboard;

    public AdminDashboardController(AdminDashboardService dashboard) {
        this.dashboard = dashboard;
    }

    @GetMapping
    public String overview(@RequestParam(defaultValue = "6") int months, Model model) {
        int period = PERIODS.contains(months) ? months : 6;
        model.addAttribute("o", dashboard.overview(period));
        model.addAttribute("period", period);
        model.addAttribute("periods", PERIODS);
        return "admin/dashboard";
    }

    @GetMapping("/audit")
    public String audit(@RequestParam(defaultValue = "") String who,
                        @RequestParam(required = false) AdminDashboardService.Area area,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                        @RequestParam(defaultValue = "0") int page, Model model) {
        int wanted = Math.min(Math.max(0, page), 10_000);
        model.addAttribute("log", dashboard.log(who, area, from, to, wanted));
        model.addAttribute("areas", AdminDashboardService.Area.values());
        model.addAttribute("who", who);
        model.addAttribute("area", area);
        model.addAttribute("from", from);
        model.addAttribute("to", to);
        model.addAttribute("page", wanted);
        return "admin/audit";
    }
}
