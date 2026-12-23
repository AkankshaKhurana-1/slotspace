package dev.slotspace.web.controller;

import dev.slotspace.repository.report.BookingSearchDao;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.AdminReportService;
import dev.slotspace.service.CatalogueService;
import dev.slotspace.service.PlatformSettings;
import dev.slotspace.service.booking.BookingGroup;
import dev.slotspace.service.booking.BookingSearch;
import dev.slotspace.service.payment.PayoutService;
import dev.slotspace.support.AccessDeniedDomainException;
import dev.slotspace.support.ValidationException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Bookings, payouts, reports, the catalogue and settings, for administrators. */
@Controller
@RequestMapping("/admin")
public class AdminDeskController {

    private static final int PAGE_SIZE = 25;
    static final List<Integer> PERIODS = List.of(3, 6, 12, 24);

    private final BookingSearch bookings;
    private final PayoutService payouts;
    private final AdminReportService reports;
    private final CatalogueService catalogue;
    private final PlatformSettings settings;

    public AdminDeskController(BookingSearch bookings, PayoutService payouts, AdminReportService reports,
                               CatalogueService catalogue, PlatformSettings settings) {
        this.bookings = bookings;
        this.payouts = payouts;
        this.reports = reports;
        this.catalogue = catalogue;
        this.settings = settings;
    }

    // ---- bookings -------------------------------------------------------------------

    @GetMapping("/bookings")
    public String bookings(@RequestParam(defaultValue = "") String q, @RequestParam(required = false) BookingGroup show,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                           @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("found", bookings.all(query(q, from, to), show, page, PAGE_SIZE));
        model.addAttribute("q", q);
        model.addAttribute("show", show);
        model.addAttribute("from", from);
        model.addAttribute("to", to);
        return "admin/bookings";
    }

    @PostMapping("/bookings.csv")
    public ResponseEntity<byte[]> bookingsCsv(@RequestParam(defaultValue = "") String q,
                                              @RequestParam(required = false) BookingGroup show,
                                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                              @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return file("bookings", reports.bookingsCsv(query(q, from, to), show, me()));
    }

    private static BookingSearchDao.Query query(String q, LocalDate from, LocalDate to) {
        return new BookingSearchDao.Query(null, null, null, q, from, to);
    }

    // ---- payouts --------------------------------------------------------------------

    @GetMapping("/payouts")
    public String payouts(Model model) {
        model.addAttribute("rows", payouts.balances());
        model.addAttribute("test", payouts.test());
        model.addAttribute("commission", settings.commissionText());
        return "admin/payouts";
    }

    @GetMapping("/payouts/{ownerId}")
    public String owner(@PathVariable Long ownerId, Model model) {
        model.addAttribute("s", payouts.statement(ownerId));
        model.addAttribute("today", LocalDate.now());
        return "admin/payout";
    }

    @PostMapping("/payouts/{ownerId}")
    public String record(@PathVariable Long ownerId, @RequestParam(required = false) BigDecimal amount,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate paidOn,
                         @RequestParam(defaultValue = "") String reference, @RequestParam(defaultValue = "") String note,
                         RedirectAttributes redirect) {
        return attempt("/admin/payouts/" + ownerId, redirect, () -> {
            payouts.record(ownerId, amount, paidOn, reference, note, me());
            return "Recorded. The owner has been told.";
        });
    }

    @PostMapping("/payouts/{ownerId}/{payoutId}/cancel")
    public String cancel(@PathVariable Long ownerId, @PathVariable Long payoutId,
                         @RequestParam(defaultValue = "") String reason, RedirectAttributes redirect) {
        return attempt("/admin/payouts/" + ownerId, redirect, () -> {
            payouts.cancel(payoutId, ownerId, reason, me());
            return "Entry cancelled. The owner has been told.";
        });
    }

    // ---- reports --------------------------------------------------------------------

    @GetMapping("/reports")
    public String reports(@RequestParam(defaultValue = "6") int months, Model model) {
        int period = PERIODS.contains(months) ? months : 6;
        model.addAttribute("r", reports.report(period));
        model.addAttribute("period", period);
        model.addAttribute("periods", PERIODS);
        model.addAttribute("today", LocalDate.now());
        return "admin/reports";
    }

    @PostMapping("/reports/months.csv")
    public ResponseEntity<byte[]> monthsCsv(@RequestParam(defaultValue = "6") int months) {
        return file("months", reports.monthsCsv(PERIODS.contains(months) ? months : 6, me()));
    }

    @PostMapping("/reports/payments.csv")
    public ResponseEntity<byte[]> paymentsCsv(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return file("payments", reports.paymentsCsv(from, to, me()));
    }

    @GetMapping("/activity")
    public String activity(Model model) {
        model.addAttribute("watch", reports.watch());
        return "admin/activity";
    }

    // ---- catalogue --------------------------------------------------------------------

    @GetMapping("/catalogue")
    public String catalogue(Model model) {
        model.addAttribute("goods", catalogue.goods());
        model.addAttribute("facilities", catalogue.facilities());
        model.addAttribute("groups", CatalogueService.GROUPS);
        return "admin/catalogue";
    }

    @PostMapping({"/catalogue/goods", "/catalogue/goods/{id}"})
    public String goods(@PathVariable(required = false) Long id, @RequestParam(defaultValue = "") String name,
                        @RequestParam(defaultValue = "") String description, @RequestParam(defaultValue = "false") boolean hazardous,
                        @RequestParam(defaultValue = "false") boolean temperature, @RequestParam(defaultValue = "false") boolean humidity,
                        RedirectAttributes redirect) {
        return attempt("/admin/catalogue", redirect, () -> {
            catalogue.saveGoods(id, name, description, hazardous, temperature, humidity, me());
            return id == null ? "Added. Owners and customers can choose it now." : "Saved.";
        });
    }

    @PostMapping({"/catalogue/facilities", "/catalogue/facilities/{id}"})
    public String facility(@PathVariable(required = false) Long id, @RequestParam(defaultValue = "") String name,
                           @RequestParam(defaultValue = "") String group, @RequestParam(defaultValue = "false") boolean security,
                           RedirectAttributes redirect) {
        return attempt("/admin/catalogue", redirect, () -> {
            catalogue.saveFacility(id, name, group, security, me());
            return id == null ? "Added. Owners and customers can choose it now." : "Saved.";
        });
    }

    @PostMapping("/catalogue/goods/{id}/switch")
    public String switchGoods(@PathVariable Long id, RedirectAttributes redirect) {
        return attempt("/admin/catalogue", redirect, () -> catalogue.switchGoods(id, me()));
    }

    @PostMapping("/catalogue/facilities/{id}/switch")
    public String switchFacility(@PathVariable Long id, RedirectAttributes redirect) {
        return attempt("/admin/catalogue", redirect, () -> catalogue.switchFacility(id, me()));
    }

    // ---- settings ---------------------------------------------------------------------

    @GetMapping("/settings")
    public String settings(Model model) {
        model.addAttribute("settings", settings.all());
        return "admin/settings";
    }

    @PostMapping("/settings")
    public String save(@RequestParam Map<String, String> form, RedirectAttributes redirect) {
        Map<PlatformSettings.Name, String> wanted = new EnumMap<>(PlatformSettings.Name.class);
        for (PlatformSettings.Name n : PlatformSettings.Name.values()) {
            wanted.put(n, form.get(n.name()));
        }
        return attempt("/admin/settings", redirect, () -> {
            List<String> changed = settings.save(wanted, me());
            return changed.isEmpty() ? "Nothing changed." : "Saved. " + String.join(". ", changed) + ".";
        });
    }

    // ---- shared -------------------------------------------------------------------------

    private static ResponseEntity<byte[]> file(String name, String csv) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("slotspace-" + name + "-" + LocalDate.now() + ".csv").build().toString())
                .cacheControl(CacheControl.noStore()).body(csv.getBytes(StandardCharsets.UTF_8));
    }

    private static String attempt(String back, RedirectAttributes redirect, Supplier<String> action) {
        try {
            redirect.addFlashAttribute("flashOk", action.get());
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
        }
        return "redirect:" + back;
    }

    private static Long me() {
        return CurrentUser.get().map(AppUser::getId).orElseThrow(
                () -> new AccessDeniedDomainException("Sign in as an administrator."));
    }
}
