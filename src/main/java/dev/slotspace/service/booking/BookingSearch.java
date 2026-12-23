package dev.slotspace.service.booking;

import dev.slotspace.domain.Booking;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.dto.response.BookingCardView;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.report.BookingSearchDao;
import dev.slotspace.repository.report.BookingSearchDao.Query;
import dev.slotspace.repository.report.BookingSearchDao.Row;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Finding bookings, with a count beside each group so an empty one is not a surprise. */
@Service
public class BookingSearch {

    /** The most rows one download holds. */
    public static final int EXPORT_LIMIT = 20_000;

    /** @param group null for all of them */
    public record Tab(BookingGroup group, String label, int count) {}

    public record Found<T>(List<T> rows, List<Tab> tabs, int total, int page, int pages) {}

    private final BookingSearchDao dao;
    private final BookingRepository bookings;
    private final BookingViewAssembler views;

    public BookingSearch(BookingSearchDao dao, BookingRepository bookings, BookingViewAssembler views) {
        this.dao = dao;
        this.bookings = bookings;
        this.views = views;
    }

    /** One person's own, as the customer or as the owner of the warehouse. */
    @Transactional(readOnly = true)
    public Found<BookingCardView> mine(Long userId, Role role, BookingGroup group, Long warehouseId, String text,
                                       int page, int size) {
        Query q = role == Role.OWNER ? new Query(null, userId, warehouseId, text, null, null)
                : new Query(userId, null, null, text, null, null);
        Found<Row> found = find(q, group, page, size);
        Map<Long, Booking> loaded = bookings.findAllById(found.rows().stream().map(Row::id).toList()).stream()
                .collect(Collectors.toMap(Booking::getId, Function.identity()));
        return new Found<>(found.rows().stream().map(r -> views.toView(loaded.get(r.id()), userId, role)).toList(),
                found.tabs(), found.total(), found.page(), found.pages());
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public Found<Row> all(Query q, BookingGroup group, int page, int size) {
        return find(q, group, page, size);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<Row> export(Query q, BookingGroup group) {
        return dao.find(q, statuses(group), 0, EXPORT_LIMIT);
    }

    private Found<Row> find(Query q, BookingGroup group, int page, int size) {
        Map<BookingStatus, Integer> counts = dao.counts(q);
        List<Tab> tabs = new ArrayList<>();
        tabs.add(new Tab(null, "All", counts.values().stream().mapToInt(Integer::intValue).sum()));
        for (BookingGroup g : BookingGroup.values()) {
            tabs.add(new Tab(g, g.label(), g.statuses().stream().mapToInt(s -> counts.getOrDefault(s, 0)).sum()));
        }
        int total = tabs.stream().filter(t -> t.group() == group).findFirst().orElseThrow().count();
        int pages = Math.max(1, (total + size - 1) / size);
        int at = Math.min(Math.max(0, page), pages - 1);
        return new Found<>(dao.find(q, statuses(group), at * size, size), tabs, total, at, pages);
    }

    private static List<BookingStatus> statuses(BookingGroup group) {
        return group == null ? List.of() : group.statuses();
    }
}
