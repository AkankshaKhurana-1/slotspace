package dev.slotspace.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.slotspace.repository.report.AdminReportDao;
import dev.slotspace.repository.report.AdminReportDao.City;
import dev.slotspace.repository.report.AdminReportDao.Month;
import dev.slotspace.repository.report.AdminReportDao.Waiting;
import dev.slotspace.repository.report.AdminReportDao.Week;
import dev.slotspace.service.payment.PaymentMode;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** What an administrator sees first, and the record of who did what. */
@Service
@PreAuthorize("hasRole('ADMIN')")
public class AdminDashboardService {

    public static final int PAGE = 50;
    private static final int WEEKS = 12;

    /** The totals are the sums of the months shown, so a tile and its chart always agree. */
    public record Overview(Waiting waiting, List<Month> months, List<Week> weeks, List<City> cities,
                           BigDecimal collected, BigDecimal refunded, int requested, int confirmed, int joined,
                           int zones, int heldToday, boolean paymentsOn, boolean test, AdminReportDao.Totals totals) {

        public BigDecimal kept() {
            return collected.subtract(refunded);
        }

        public boolean anyMoney() {
            return collected.signum() > 0 || refunded.signum() > 0;
        }

        public boolean anyBookings() {
            return requested > 0 || confirmed > 0;
        }
    }

    /** Groups an administrator can filter by. Every action starts with one of these prefixes. */
    public enum Area {
        BOOKINGS("Bookings", "BOOKING_"),
        MONEY("Payments, refunds and payouts", "PAYMENT_", "REFUND_", "PAYOUT_"),
        LISTINGS("Listings", "WAREHOUSE_", "ZONE_", "DOCUMENT_"),
        FEEDBACK("Disputes and reviews", "DISPUTE_", "REVIEW_"),
        ACCOUNTS("Accounts and sign-ins", "LOGIN", "ACCOUNT_", "PASSWORD_", "PROFILE_"),
        PLATFORM("Settings and downloads", "SETTINGS_", "CATALOGUE_", "REPORT_");

        private final String label;
        private final List<String> prefixes;

        Area(String label, String... prefixes) {
            this.label = label;
            this.prefixes = List.of(prefixes);
        }

        public String label() {
            return label;
        }

        public List<String> prefixes() {
            return prefixes;
        }
    }

    public record Logged(Instant at, String who, String email, String action, String subject, String link,
                         List<String> details, String ip) {}

    public record Log(List<Logged> entries, boolean more) {}

    private final AdminReportDao reports;
    private final PaymentMode mode;
    private final ObjectMapper json;

    public AdminDashboardService(AdminReportDao reports, PaymentMode mode, ObjectMapper json) {
        this.reports = reports;
        this.mode = mode;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public Overview overview(int monthCount) {
        LocalDate today = LocalDate.now();
        List<Month> months = reports.months(monthCount, mode.isTest());
        List<City> cities = reports.cities(today, months.get(0).month(), mode.isTest());
        return new Overview(reports.waiting(), months, reports.weeksAhead(today, WEEKS), cities,
                months.stream().map(Month::collected).reduce(BigDecimal.ZERO, BigDecimal::add),
                months.stream().map(Month::refunded).reduce(BigDecimal.ZERO, BigDecimal::add),
                months.stream().mapToInt(Month::requested).sum(),
                months.stream().mapToInt(Month::confirmed).sum(),
                months.stream().mapToInt(Month::joined).sum(),
                cities.stream().mapToInt(City::zones).sum(), cities.stream().mapToInt(City::heldToday).sum(),
                mode.isOn(), mode.isTest(), reports.totals());
    }

    @Transactional(readOnly = true)
    public Log log(String who, Area area, LocalDate from, LocalDate to, int page) {
        List<Logged> found = reports.audit(who, area == null ? List.of() : area.prefixes(), from, to,
                        page * PAGE, PAGE + 1).stream().map(this::logged).toList();
        return new Log(found.subList(0, Math.min(PAGE, found.size())), found.size() > PAGE);
    }

    /** What one account did, and what was done to it. */
    @Transactional(readOnly = true)
    public List<Logged> history(Long userId, int limit) {
        return reports.auditFor(userId, limit).stream().map(this::logged).toList();
    }

    private Logged logged(AdminReportDao.Entry e) {
        return new Logged(e.at(), e.who() == null ? "The platform" : e.who(), e.email(),
                readable(e.action()), e.subject(), e.link(), details(e.details()), e.ip());
    }

    private List<String> details(String raw) {
        List<String> out = new ArrayList<>();
        if (raw != null) {
            try {
                JsonNode node = json.readTree(raw);
                node.fields().forEachRemaining(f -> out.add(readable(f.getKey()) + ": " + f.getValue().asText()));
            } catch (JsonProcessingException e) {
                out.add(raw);
            }
        }
        return out;
    }

    /** "REFUND_DECIDED" and "locationConfirmed" both become ordinary words. */
    static String readable(String code) {
        String words = (code.equals(code.toUpperCase(Locale.ROOT)) ? code : code.replaceAll("([a-z])([A-Z])", "$1 $2"))
                .replace('_', ' ').toLowerCase(Locale.ROOT);
        return words.isEmpty() ? "" : (Character.toUpperCase(words.charAt(0)) + words.substring(1)).replaceAll("\\bGst\\b", "GST");
    }
}
