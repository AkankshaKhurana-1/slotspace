package dev.slotspace.service;

import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.repository.report.OwnerReportDao;
import dev.slotspace.repository.report.OwnerReportDao.Activity;
import dev.slotspace.repository.report.OwnerReportDao.Days;
import dev.slotspace.repository.report.OwnerReportDao.Outcome;
import dev.slotspace.repository.report.OwnerReportDao.Zone;
import dev.slotspace.service.payment.PaymentMode;
import dev.slotspace.support.Money;
import dev.slotspace.support.NotFoundException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** How one owner's zones are doing. */
@Service
@PreAuthorize("hasRole('OWNER')")
public class OwnerAnalyticsService {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final int WEEKS = 12;

    /** Shares of the zone-days there were. Null when there were none, which is not the same as zero. */
    public record Use(LocalDate from, long offered, long held, long closed) {
        public BigDecimal booked() {
            return share(held, offered);
        }

        /** Rounded together with what is booked, so that the three always make 100. */
        public BigDecimal shut() {
            return offered == 0 ? null : share(held + closed, offered).subtract(booked());
        }

        public BigDecimal free() {
            return offered == 0 ? null : BigDecimal.valueOf(100).subtract(share(held + closed, offered));
        }
    }

    public record Month(LocalDate month, BigDecimal collected, BigDecimal refunded, int requested, int confirmed) {}

    public record ZoneRow(Zone zone, Use use, int requested, int confirmed, BigDecimal kept) {}

    public record Became(String label, int count, BigDecimal percent) {}

    public record Choice(Long id, String name) {}

    public record Report(List<Choice> warehouses, Choice chosen, List<Month> months, List<Use> use, List<Use> ahead,
                         List<ZoneRow> zones, List<Became> became, Use overall, BigDecimal collected,
                         BigDecimal refunded, int requested, int confirmed, int settled, int booked,
                         BigDecimal conversion, String usualAnswer, boolean paymentsOn, boolean test) {
        public BigDecimal kept() {
            return collected.subtract(refunded);
        }

        public String money(BigDecimal amount) {
            return Money.format(amount);
        }

        public boolean anyMoney() {
            return collected.signum() > 0 || refunded.signum() > 0;
        }

        public boolean anyBookings() {
            return requested > 0 || confirmed > 0;
        }

        /** Whether customers can book anything now. */
        public boolean live() {
            return ahead.stream().anyMatch(u -> u.offered() > 0);
        }
    }

    private final OwnerReportDao reports;
    private final WarehouseRepository warehouses;
    private final PaymentMode mode;

    public OwnerAnalyticsService(OwnerReportDao reports, WarehouseRepository warehouses, PaymentMode mode) {
        this.reports = reports;
        this.warehouses = warehouses;
        this.mode = mode;
    }

    /** @param warehouseId one of the owner's own, or null for all of them */
    @Transactional(readOnly = true)
    public Report report(Long ownerId, Long warehouseId, int monthCount) {
        List<Choice> choices = warehouses.findByOwnerIdOrderByCreatedAtDesc(ownerId).stream()
                .map(w -> new Choice(w.getId(), w.getName())).toList();
        Choice chosen = warehouseId == null ? null : choices.stream().filter(c -> c.id().equals(warehouseId))
                .findFirst().orElseThrow(() -> new NotFoundException("Warehouse", warehouseId));

        LocalDate today = LocalDate.now(INDIA);
        LocalDate since = today.withDayOfMonth(1).minusMonths(monthCount - 1L);
        List<LocalDate> months = IntStream.range(0, monthCount).mapToObj(since::plusMonths).toList();
        List<Days> past = reports.monthsHeld(ownerId, warehouseId, since, today);
        List<Days> coming = reports.weeksAhead(ownerId, warehouseId, today, WEEKS);
        List<Activity> activity = reports.activity(ownerId, warehouseId, since, mode.isTest());

        List<Month> byMonth = months.stream().map(m -> {
            List<Activity> in = activity.stream().filter(a -> a.month().equals(m)).toList();
            return new Month(m, sum(in, Activity::collected), sum(in, Activity::refunded),
                    total(in, Activity::requested), total(in, Activity::confirmed));
        }).toList();

        Map<Long, List<Days>> daysOf = past.stream().collect(Collectors.groupingBy(Days::zoneId));
        Map<Long, List<Activity>> activityOf = activity.stream().collect(Collectors.groupingBy(Activity::zoneId));
        List<ZoneRow> zones = reports.zones(ownerId, warehouseId).stream().map(z -> {
            List<Activity> of = activityOf.getOrDefault(z.id(), List.of());
            return new ZoneRow(z, use(since, daysOf.getOrDefault(z.id(), List.of())), total(of, Activity::requested),
                    total(of, Activity::confirmed), sum(of, Activity::collected).subtract(sum(of, Activity::refunded)));
        }).sorted(Comparator.comparing((ZoneRow r) -> r.use().offered() == 0)
                .thenComparing(r -> r.use().offered() == 0 ? 0 : -(double) r.use().held() / r.use().offered())
                .thenComparing(r -> -r.requested())).toList();

        Map<Outcome, Integer> outcomes = reports.outcomes(ownerId, warehouseId, since);
        int requests = outcomes.values().stream().mapToInt(Integer::intValue).sum();
        int booked = outcomes.getOrDefault(Outcome.BOOKED, 0);
        int settled = requests - outcomes.getOrDefault(Outcome.WAITING_FOR_OWNER, 0)
                - outcomes.getOrDefault(Outcome.WAITING_FOR_PAYMENT, 0);
        List<Became> became = new ArrayList<>();
        for (Outcome o : Outcome.values()) {
            int n = outcomes.getOrDefault(o, 0);
            if (n > 0 || o == Outcome.BOOKED) {
                became.add(new Became(words(o), n, share(n, requests)));
            }
        }

        return new Report(choices, chosen, byMonth,
                months.stream().map(m -> use(m, in(past, m))).toList(),
                IntStream.range(0, WEEKS).mapToObj(today::plusWeeks).map(w -> use(w, in(coming, w))).toList(),
                zones, became, use(since, past),
                sum(byMonth, Month::collected), sum(byMonth, Month::refunded),
                total(byMonth, Month::requested), total(byMonth, Month::confirmed),
                settled, booked, share(booked, settled),
                inWords(reports.usualAnswer(ownerId, warehouseId, since)), mode.isOn(), mode.isTest());
    }

    private static List<Days> in(List<Days> days, LocalDate from) {
        return days.stream().filter(d -> d.from().equals(from)).toList();
    }

    private static Use use(LocalDate from, Collection<Days> days) {
        return new Use(from, days.stream().mapToLong(Days::offered).sum(),
                days.stream().mapToLong(Days::held).sum(), days.stream().mapToLong(Days::closed).sum());
    }

    private static <T> BigDecimal sum(Collection<T> of, Function<T, BigDecimal> what) {
        return of.stream().map(what).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static <T> int total(Collection<T> of, ToIntFunction<T> what) {
        return of.stream().mapToInt(what).sum();
    }

    /** To one decimal, or null when there is nothing to take a share of. */
    static BigDecimal share(long part, long whole) {
        return whole == 0 ? null
                : BigDecimal.valueOf(part * 100).divide(BigDecimal.valueOf(whole), 1, RoundingMode.HALF_UP);
    }

    private static String words(Outcome o) {
        return switch (o) {
            case BOOKED -> "Paid for and booked";
            case WAITING_FOR_OWNER -> "Waiting for you";
            case WAITING_FOR_PAYMENT -> "Accepted, not paid yet";
            case DECLINED -> "You declined";
            case UNPAID -> "Accepted, never paid";
            case CANCELLED -> "Cancelled before payment";
        };
    }

    static String inWords(Duration d) {
        if (d == null) {
            return null;
        }
        long hours = Math.round(d.toMinutes() / 60.0);
        if (hours < 1) {
            return "Under an hour";
        }
        if (hours < 48) {
            return hours + (hours == 1 ? " hour" : " hours");
        }
        return Math.round(hours / 24.0) + " days";
    }
}
