package dev.slotspace.service;

import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.repository.report.AdminReportDao;
import dev.slotspace.repository.report.BookingSearchDao;
import dev.slotspace.repository.report.PlatformReportDao;
import dev.slotspace.repository.report.PlatformReportDao.Signal;
import dev.slotspace.service.booking.BookingGroup;
import dev.slotspace.service.booking.BookingSearch;
import dev.slotspace.service.payment.PaymentMode;
import dev.slotspace.support.Csv;
import dev.slotspace.support.ValidationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/** Reports to read or download, and accounts worth a look. */
@Service
@PreAuthorize("hasRole('ADMIN')")
public class AdminReportService {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(INDIA);
    public static final int MOST_ROWS = 20_000;
    public static final int DAYS = 90;
    private static final int SIGNALS = 25;

    public record Report(List<PlatformReportDao.Growth> growth, List<PlatformReportDao.Place> places,
                         List<PlatformReportDao.Kind> kinds, PlatformReportDao.Verification verification) {
        public boolean anyGrowth() {
            return growth.stream().anyMatch(g -> g.customers() + g.owners() + g.listings() > 0);
        }
    }

    /** One rule and what it found. A reason to look, never a finding of guilt. */
    public record Watch(String title, String why, List<Signal> found) {}

    private final PlatformReportDao dao;
    private final AdminReportDao figures;
    private final BookingSearch bookings;
    private final PaymentMode mode;
    private final AuditService audit;

    public AdminReportService(PlatformReportDao dao, AdminReportDao figures, BookingSearch bookings, PaymentMode mode,
                              AuditService audit) {
        this.dao = dao;
        this.figures = figures;
        this.bookings = bookings;
        this.mode = mode;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public Report report(int months) {
        return new Report(dao.growth(months), dao.places(), dao.kinds(),
                dao.verification(YearMonth.now(INDIA).minusMonths(months - 1L).atDay(1)));
    }

    @Transactional(readOnly = true)
    public List<Watch> watch() {
        return List.of(
                new Watch("Wrong passwords", "Sign-ins stopped after too many tries in the last " + DAYS
                        + " days. Often a forgotten password, sometimes someone guessing.", dao.stoppedSignIns(DAYS, SIGNALS)),
                new Watch("Space held and not paid for", "Customers with three or more accepted bookings in " + DAYS
                        + " days that ran out unpaid, and that is at least half of theirs.", dao.unpaidHolders(DAYS, SIGNALS)),
                new Watch("Several disputes", "Three or more disputes in " + DAYS + " days, whoever opened them.",
                        dao.disputed(DAYS, SIGNALS)),
                new Watch("The same file under two owners", "Identical photographs or documents. It can be honest: "
                        + "two owners may let parts of one building.", dao.sharedFiles(SIGNALS)),
                new Watch("The same phone number", "It can be one person with a customer and an owner account.",
                        dao.sharedPhones(SIGNALS)));
    }

    // ---- downloads ----------------------------------------------------------------

    @Transactional
    public String bookingsCsv(BookingSearchDao.Query q, BookingGroup group, Long adminId) {
        List<BookingSearchDao.Row> rows = bookings.export(q, group);
        log(adminId, "bookings", rows.size());
        return Csv.of(List.of("Reference", "Status", "Requested", "Warehouse", "City", "Zone", "First day", "Last day",
                "Area (sq ft)", "Price (INR)", "Customer", "Customer email", "Owner", "Owner email"),
                rows.stream().<List<?>>map(r -> java.util.Arrays.asList(r.reference(), label(r.status()), stamp(r.requested()),
                        r.warehouse(), r.city(), r.zone(), r.from(), r.to(), r.area(), r.price(), r.customer(),
                        r.customerEmail(), r.owner(), r.ownerEmail())).toList());
    }

    @Transactional
    public String paymentsCsv(LocalDate from, LocalDate to, Long adminId) {
        if (to.isBefore(from)) {
            throw new ValidationException("The last day cannot be before the first.");
        }
        List<PlatformReportDao.PaymentRow> rows = dao.payments(from, to, MOST_ROWS);
        log(adminId, "payments", rows.size());
        return Csv.of(List.of("Booking", "Paid", "Amount (INR)", "Refunded (INR)", "Status", "Test payment", "Provider payment",
                "Customer email", "Warehouse", "Owner email"),
                rows.stream().<List<?>>map(r -> java.util.Arrays.asList(r.reference(), stamp(r.paid()), r.amount(), r.refunded(),
                        r.status().toLowerCase().replace('_', ' '), r.test() ? "yes" : "no", r.providerId(), r.customer(),
                        r.warehouse(), r.owner())).toList());
    }

    @Transactional
    public String monthsCsv(int months, Long adminId) {
        List<AdminReportDao.Month> money = figures.months(months, mode.isTest());
        List<PlatformReportDao.Growth> growth = dao.growth(months);
        log(adminId, "months", months);
        String kind = mode.isTest() ? "test payments, INR" : "INR";
        return Csv.of(List.of("Month", "Collected (" + kind + ")", "Refunded (" + kind + ")", "Requests", "Confirmed",
                "New customers", "New owners", "New listings"),
                java.util.stream.IntStream.range(0, money.size()).<List<?>>mapToObj(i -> List.of(
                        YearMonth.from(money.get(i).month()), money.get(i).collected(), money.get(i).refunded(),
                        money.get(i).requested(), money.get(i).confirmed(), growth.get(i).customers(),
                        growth.get(i).owners(), growth.get(i).listings())).toList());
    }

    /** Downloads carry names and addresses out of the application, so each one is on the record. */
    private void log(Long adminId, String what, int rows) {
        audit.recordWithin(adminId, "REPORT_DOWNLOADED", null, null, Map.of("report", what, "rows", rows));
    }

    private static String label(BookingStatus s) {
        return s.label();
    }

    private static String stamp(Instant at) {
        return STAMP.format(at);
    }
}
