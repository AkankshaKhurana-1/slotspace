package dev.slotspace.repository.report;

import dev.slotspace.domain.enums.BookingStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Bookings, looked up by the people on them or by an administrator. */
@Repository
public class BookingSearchDao {

    /**
     * What to look for; null means any.
     *
     * @param customerId only this customer's; @param ownerId only bookings of this owner's warehouses
     * @param text       part of a reference, a warehouse's name or somebody's name or address
     * @param from       only stays that are still going on this day or later; @param to that have begun by this day
     */
    public record Query(Long customerId, Long ownerId, Long warehouseId, String text, LocalDate from, LocalDate to) {}

    public record Row(Long id, String reference, BookingStatus status, String warehouse, String city, String zone,
                      LocalDate from, LocalDate to, BigDecimal area, BigDecimal price, String customer,
                      String customerEmail, String owner, String ownerEmail, Instant requested) {}

    private static final String FROM = """
            \sFROM bookings b JOIN warehouses w ON w.id = b.warehouse_id JOIN warehouse_zones z ON z.id = b.zone_id
             JOIN users c ON c.id = b.customer_id JOIN users o ON o.id = w.owner_id WHERE\s""";

    private final NamedParameterJdbcTemplate jdbc;

    public BookingSearchDao(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<BookingStatus, Integer> counts(Query q) {
        MapSqlParameterSource p = new MapSqlParameterSource();
        Map<BookingStatus, Integer> out = new EnumMap<>(BookingStatus.class);
        jdbc.query("SELECT b.status, count(*) AS n" + FROM + where(q, p) + " GROUP BY b.status", p,
                rs -> { out.put(BookingStatus.valueOf(rs.getString("status")), rs.getInt("n")); });
        return out;
    }

    /** @param statuses empty for all of them */
    public List<Row> find(Query q, Collection<BookingStatus> statuses, int offset, int limit) {
        MapSqlParameterSource p = new MapSqlParameterSource("offset", offset).addValue("limit", limit);
        String where = where(q, p);
        if (!statuses.isEmpty()) {
            where += " AND b.status IN (:statuses)";
            p.addValue("statuses", statuses.stream().map(Enum::name).toList());
        }
        return jdbc.query("""
                SELECT b.id, b.reference, b.status, w.name AS warehouse, w.city, z.code, b.start_date, b.end_date, b.area_sqft,
                       b.price_total, c.full_name AS customer, c.email AS customer_email, o.full_name AS owner,
                       o.email AS owner_email, b.created_at""" + FROM + where
                + " ORDER BY b.created_at DESC, b.id DESC LIMIT :limit OFFSET :offset", p, (rs, i) -> new Row(
                rs.getLong("id"), rs.getString("reference"), BookingStatus.valueOf(rs.getString("status")),
                rs.getString("warehouse"), rs.getString("city"), rs.getString("code"),
                rs.getObject("start_date", LocalDate.class), rs.getObject("end_date", LocalDate.class),
                rs.getBigDecimal("area_sqft"), rs.getBigDecimal("price_total"), rs.getString("customer"),
                rs.getString("customer_email"), rs.getString("owner"), rs.getString("owner_email"),
                rs.getTimestamp("created_at").toInstant()));
    }

    private static String where(Query q, MapSqlParameterSource p) {
        List<String> all = new ArrayList<>(List.of("TRUE"));
        if (q.customerId() != null) {
            all.add("b.customer_id = :customer");
            p.addValue("customer", q.customerId());
        }
        if (q.ownerId() != null) {
            all.add("w.owner_id = :owner");
            p.addValue("owner", q.ownerId());
        }
        if (q.warehouseId() != null) {
            all.add("b.warehouse_id = :warehouse");
            p.addValue("warehouse", q.warehouseId());
        }
        if (q.text() != null && !q.text().isBlank()) {
            // A customer is not told who owns a warehouse, so must not be able to search by it.
            all.add("(b.reference ILIKE :text OR w.name ILIKE :text"
                    + (q.customerId() != null ? "" : " OR c.full_name ILIKE :text OR c.email ILIKE :text")
                    + (q.customerId() != null || q.ownerId() != null ? "" : " OR o.full_name ILIKE :text OR o.email ILIKE :text")
                    + ")");
            p.addValue("text", AdminUserDao.like(q.text()));
        }
        if (q.from() != null) {
            all.add("b.end_date >= :from");
            p.addValue("from", q.from());
        }
        if (q.to() != null) {
            all.add("b.start_date <= :to");
            p.addValue("to", q.to());
        }
        return String.join(" AND ", all);
    }
}
