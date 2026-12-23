package dev.slotspace.service;

import dev.slotspace.domain.Booking;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.ZoneBlackout;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.repository.WarehouseZoneRepository;
import dev.slotspace.repository.ZoneBlackoutRepository;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.ValidationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Which zones are free on which days, and the dates an owner has closed. */
@Service
public class AvailabilityService {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    /** How far ahead the calendar goes, and dates may be closed. */
    private static final int MONTHS_AHEAD = 24;

    /** @param state free, held, pending, closed, off or past; @param mark a letter, so colour is never the only sign */
    public record Cell(String state, String mark, String title) {}

    public record Day(int number, String weekday, boolean weekend, boolean today) {}

    public record Row(Long zoneId, String code, String name, List<Cell> cells) {}

    /** @param previous null when there is nothing earlier to show; @param next the same for later */
    public record Calendar(String title, YearMonth month, YearMonth previous, YearMonth next, List<Day> days,
                           List<Row> rows) {}

    public record Closure(Long id, String zone, LocalDate from, LocalDate to, String reason, boolean begun) {}

    public record Zone(Long id, String code, String name) {}

    /** @param requests how many waiting requests now cannot be accepted */
    public record Closed(int zones, int requests) {}

    private final WarehouseRepository warehouses;
    private final WarehouseZoneRepository zones;
    private final BookingRepository bookings;
    private final ZoneBlackoutRepository closures;
    private final AuditService audit;

    public AvailabilityService(WarehouseRepository warehouses, WarehouseZoneRepository zones, BookingRepository bookings,
                               ZoneBlackoutRepository closures, AuditService audit) {
        this.warehouses = warehouses;
        this.zones = zones;
        this.bookings = bookings;
        this.closures = closures;
        this.audit = audit;
    }

    /** @param owner also shows zones not on offer, and which booking holds a day */
    @Transactional(readOnly = true)
    public Calendar calendar(Long warehouseId, YearMonth wanted, boolean owner) {
        LocalDate today = LocalDate.now(INDIA);
        YearMonth first = YearMonth.from(today);
        YearMonth last = first.plusMonths(MONTHS_AHEAD);
        YearMonth month = wanted == null || wanted.isBefore(first) ? first : wanted.isAfter(last) ? last : wanted;

        List<WarehouseZone> shown = zones.findByWarehouseIdOrderByCodeAsc(warehouseId).stream()
                .filter(z -> owner || z.getStatus() == ZoneStatus.ACTIVE).toList();
        List<Long> ids = shown.stream().map(WarehouseZone::getId).toList();
        Set<BookingStatus> taking = EnumSet.copyOf(BookingStatus.HOLDING_STATUSES);
        taking.add(BookingStatus.REQUESTED);
        Map<Long, List<Booking>> booked = ids.isEmpty() ? Map.of()
                : bookings.findConflictingForZones(ids, month.atDay(1), month.atEndOfMonth(), taking).stream()
                        .collect(Collectors.groupingBy(b -> b.getZone().getId()));
        Map<Long, List<ZoneBlackout>> shut = ids.isEmpty() ? Map.of()
                : closures.findOverlappingForZones(ids, month.atDay(1), month.atEndOfMonth()).stream()
                        .collect(Collectors.groupingBy(b -> b.getZone().getId()));

        List<LocalDate> dates = month.atDay(1).datesUntil(month.plusMonths(1).atDay(1)).toList();
        List<Row> rows = shown.stream().map(z -> new Row(z.getId(), z.getCode(), z.getName(), dates.stream()
                .map(d -> cell(z, d, today, booked.getOrDefault(z.getId(), List.of()),
                        shut.getOrDefault(z.getId(), List.of()), owner)).toList())).toList();
        return new Calendar(MONTH.format(month), month, month.equals(first) ? null : month.minusMonths(1),
                month.equals(last) ? null : month.plusMonths(1),
                dates.stream().map(d -> new Day(d.getDayOfMonth(),
                        d.getDayOfWeek().getDisplayName(TextStyle.NARROW, Locale.ENGLISH),
                        d.getDayOfWeek().getValue() > 5, d.equals(today))).toList(), rows);
    }

    private static Cell cell(WarehouseZone z, LocalDate d, LocalDate today, List<Booking> booked,
                             List<ZoneBlackout> shut, boolean owner) {
        String when = DAY.format(d) + ": ";
        if (d.isBefore(today)) {
            return new Cell("past", "", when + "past");
        }
        List<Booking> on = booked.stream().filter(b -> !d.isBefore(b.getStartDate()) && !d.isAfter(b.getEndDate())).toList();
        for (Booking b : on) {
            if (b.getStatus().holdsZone()) {
                return new Cell("held", "B", when + "booked" + (owner ? " (" + b.getReference() + ")" : ""));
            }
        }
        for (ZoneBlackout c : shut) {
            if (c.overlaps(d, d)) {
                return new Cell("closed", "C", when + "closed" + (owner && c.getReason() != null ? ", " + c.getReason() : ""));
            }
        }
        if (z.getStatus() != ZoneStatus.ACTIVE) {
            return new Cell("off", "–", when + "zone not offered");
        }
        return on.isEmpty() ? new Cell("free", "", when + "free")
                : new Cell("pending", "R", when + (owner ? "requested (" + on.get(0).getReference() + ")" : "requested by someone, not yet booked"));
    }

    // ---- the owner's own -------------------------------------------------------

    @Transactional(readOnly = true)
    public List<Zone> zonesOf(Long warehouseId, Long ownerId) {
        owned(warehouseId, ownerId);
        return zones.findByWarehouseIdOrderByCodeAsc(warehouseId).stream()
                .map(z -> new Zone(z.getId(), z.getCode(), z.getName())).toList();
    }

    /** Closures that have not ended. */
    @Transactional(readOnly = true)
    public List<Closure> closures(Long warehouseId, Long ownerId) {
        owned(warehouseId, ownerId);
        LocalDate today = LocalDate.now(INDIA);
        return closures.findCurrent(warehouseId, today).stream().map(b -> new Closure(b.getId(),
                b.getZone().getCode() + " " + b.getZone().getName(), b.getStartDate(), b.getEndDate(), b.getReason(),
                b.getStartDate().isBefore(today))).toList();
    }

    /**
     * Closes one zone, or all of them, for some dates. All or nothing: a booking
     * that already holds one of the days stands, and is named.
     */
    @Transactional
    public Closed close(Long warehouseId, Long ownerId, Long zoneId, LocalDate from, LocalDate to, String reason) {
        owned(warehouseId, ownerId);
        LocalDate today = LocalDate.now(INDIA);
        if (from == null || to == null) {
            throw new ValidationException("Give the first and the last day to close.");
        }
        if (to.isBefore(from)) {
            throw new ValidationException("The last day cannot be before the first.");
        }
        if (from.isBefore(today)) {
            throw new ValidationException("Days that have passed cannot be closed. Start from today or later.");
        }
        if (to.isAfter(today.plusMonths(MONTHS_AHEAD))) {
            throw new ValidationException("Dates can be closed up to two years ahead. To stop offering a zone for good, "
                    + "mark it inactive.");
        }
        String why = reason == null || reason.isBlank() ? null : reason.strip();
        if (why != null && why.length() > 200) {
            throw new ValidationException("Keep the reason under 200 characters.");
        }
        List<Long> ids = zones.findByWarehouseIdOrderByCodeAsc(warehouseId).stream().map(WarehouseZone::getId)
                .filter(id -> zoneId == null || id.equals(zoneId)).sorted().toList();
        if (ids.isEmpty()) {
            throw zoneId == null ? new ValidationException("Add a zone first.") : new NotFoundException("Zone", zoneId);
        }
        // The same lock an acceptance takes, so a booking and a closure cannot cross.
        List<WarehouseZone> chosen = ids.stream().map(id -> zones.lockById(id).orElseThrow()).toList();
        List<String> problems = new ArrayList<>();
        bookings.findConflictingForZones(ids, from, to, BookingStatus.HOLDING_STATUSES).forEach(b -> problems.add(
                b.getReference() + " holds zone " + b.getZone().getCode() + " from " + DAY.format(b.getStartDate())
                        + " to " + DAY.format(b.getEndDate())));
        closures.findOverlappingForZones(ids, from, to).forEach(c -> problems.add("zone " + c.getZone().getCode()
                + " is already closed from " + DAY.format(c.getStartDate()) + " to " + DAY.format(c.getEndDate())));
        if (!problems.isEmpty()) {
            throw new ValidationException("Nothing was closed: " + String.join("; ", problems.subList(0, Math.min(4, problems.size())))
                    + (problems.size() > 4 ? "; and " + (problems.size() - 4) + " more" : "") + ".");
        }
        for (WarehouseZone z : chosen) {
            ZoneBlackout c = new ZoneBlackout();
            c.setZone(z);
            c.setStartDate(from);
            c.setEndDate(to);
            c.setReason(why);
            closures.save(c);
            audit.recordWithin(ownerId, "ZONE_CLOSED", "WarehouseZone", z.getId(),
                    Map.of("from", from.toString(), "to", to.toString()));
        }
        return new Closed(chosen.size(),
                bookings.findConflictingForZones(ids, from, to, List.of(BookingStatus.REQUESTED)).size());
    }

    /** Opens the days still to come. Days already gone stay on record as closed. */
    @Transactional
    public void reopen(Long warehouseId, Long ownerId, Long closureId) {
        owned(warehouseId, ownerId);
        ZoneBlackout c = closures.findById(closureId)
                .filter(x -> x.getZone().getWarehouse().getId().equals(warehouseId))
                .orElseThrow(() -> new NotFoundException("Closure", closureId));
        LocalDate today = LocalDate.now(INDIA);
        if (c.getEndDate().isBefore(today)) {
            throw new ValidationException("Those dates have already passed.");
        }
        if (c.getStartDate().isBefore(today)) {
            c.setEndDate(today.minusDays(1));
        } else {
            closures.delete(c);
        }
        audit.recordWithin(ownerId, "ZONE_REOPENED", "WarehouseZone", c.getZone().getId(),
                Map.of("from", c.getStartDate().toString()));
    }

    private Warehouse owned(Long warehouseId, Long ownerId) {
        return warehouses.findById(warehouseId).filter(w -> w.getOwner().getId().equals(ownerId))
                .orElseThrow(() -> new NotFoundException("Warehouse", warehouseId));
    }
}
