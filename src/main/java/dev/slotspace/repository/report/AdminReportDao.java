package dev.slotspace.repository.report;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Figures for administrators, counted from the records every time they are asked
 * for. Months and days are Indian ones. Test and real payments are never added
 * together: every money query takes one or the other.
 */
@Repository
public class AdminReportDao {

    public record Month(LocalDate month, BigDecimal collected, BigDecimal refunded,
                        int requested, int confirmed, int joined) {}

    /** @param held zone-days held; @param offered zone-days on offer */
    public record Week(LocalDate from, long held, long offered) {
        public BigDecimal percent() {
            return offered == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(held * 1000 / offered).movePointLeft(1);
        }
    }

    public record City(String city, int warehouses, int zones, int heldToday, BigDecimal collected,
                       BigDecimal rating, int reviews) {}

    public record Waiting(int listings, int newPhotos, int disputes, int refunds, int stuckRefunds, int reviews) {
        public int total() {
            return listings + newPhotos + disputes + refunds + stuckRefunds + reviews;
        }
    }

    /** Everything there is now, whatever the period. */
    public record Totals(int customers, int owners, int suspended, int warehouses, int live, int bookings, int active) {}

    /** @param subject what it happened to, in words; @param link where to see it, or null */
    public record Entry(Instant at, String who, String email, String action, String subject, String link,
                        String details, String ip) {}

    private static final String LOCAL = " AT TIME ZONE 'Asia/Kolkata'";
    private static final String OFFERED = """
            SELECT z.id, w.city FROM warehouse_zones z JOIN warehouses w ON w.id = z.warehouse_id
             WHERE z.status = 'ACTIVE' AND w.status = 'VERIFIED'""";
    /** The same statuses the database itself treats as occupying a zone. */
    private static final String HOLDS = "('OWNER_APPROVED','PAYMENT_PENDING','CONFIRMED','COMPLETED')";

    private final NamedParameterJdbcTemplate jdbc;

    public AdminReportDao(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** One row a month, oldest first, months in which nothing happened included. */
    public List<Month> months(int count, boolean test) {
        String sql = """
                WITH m AS (
                    SELECT generate_series(date_trunc('month', now()%1$s) - make_interval(months => :back),
                                           date_trunc('month', now()%1$s), interval '1 month') AS month)
                SELECT m.month::date AS month,
                  (SELECT coalesce(sum(p.amount), 0) FROM payments p WHERE p.test_mode = :test
                      AND p.paid_at IS NOT NULL AND date_trunc('month', p.paid_at%1$s) = m.month) AS collected,
                  (SELECT coalesce(sum(r.amount), 0) FROM refunds r JOIN payments p ON p.id = r.payment_id
                    WHERE p.test_mode = :test AND r.status = 'PROCESSED'
                      AND date_trunc('month', r.processed_at%1$s) = m.month) AS refunded,
                  (SELECT count(*) FROM bookings b WHERE date_trunc('month', b.created_at%1$s) = m.month) AS requested,
                  (SELECT count(*) FROM bookings b WHERE date_trunc('month', b.confirmed_at%1$s) = m.month) AS confirmed,
                  (SELECT count(*) FROM users u WHERE u.role <> 'ADMIN'
                      AND date_trunc('month', u.created_at%1$s) = m.month) AS joined
                FROM m ORDER BY m.month""".formatted(LOCAL);
        return jdbc.query(sql, Map.of("back", count - 1, "test", test), (rs, i) -> new Month(
                rs.getObject("month", LocalDate.class), rs.getBigDecimal("collected"), rs.getBigDecimal("refunded"),
                rs.getInt("requested"), rs.getInt("confirmed"), rs.getInt("joined")));
    }

    /** How much of what is offered now is already taken, week by week from today. */
    public List<Week> weeksAhead(LocalDate today, int count) {
        // Holds on one zone never overlap (the database refuses it), so their days can simply be added up.
        String sql = """
                WITH offered AS (%s),
                     weeks AS (SELECT n AS week, CAST(:today AS date) + n * 7 AS first, CAST(:today AS date) + n * 7 + 6 AS last
                                 FROM generate_series(0, CAST(:count AS int) - 1) n),
                     holds AS MATERIALIZED (SELECT b.start_date, b.end_date FROM bookings b JOIN offered o ON o.id = b.zone_id
                                WHERE b.status IN %s AND b.end_date >= :today AND b.start_date < CAST(:today AS date) + CAST(:count AS int) * 7)
                SELECT w.week, (SELECT count(*) FROM offered) * 7 AS offered,
                       (SELECT coalesce(sum(least(h.end_date, w.last) - greatest(h.start_date, w.first) + 1), 0)
                          FROM holds h WHERE h.start_date <= w.last AND h.end_date >= w.first) AS held
                  FROM weeks w ORDER BY w.week""".formatted(OFFERED, HOLDS);
        return jdbc.query(sql, Map.of("today", today, "count", count), (rs, i) ->
                new Week(today.plusWeeks(rs.getInt("week")), rs.getLong("held"), rs.getLong("offered")));
    }

    public List<City> cities(LocalDate today, LocalDate since, boolean test) {
        String sql = """
                WITH offered AS (%1$s),
                     held AS (SELECT DISTINCT b.zone_id FROM bookings b
                               WHERE :today BETWEEN b.start_date AND b.end_date AND b.status IN %2$s),
                     space AS (SELECT o.city, count(*) AS zones, count(h.zone_id) AS held_today
                                 FROM offered o LEFT JOIN held h ON h.zone_id = o.id GROUP BY o.city),
                     money AS (SELECT x.city, sum(p.amount) AS collected FROM payments p
                                 JOIN bookings b ON b.id = p.booking_id JOIN warehouses x ON x.id = b.warehouse_id
                                WHERE p.test_mode = :test AND (p.paid_at%3$s)::date >= :since GROUP BY x.city),
                     places AS (SELECT w.city, count(*) FILTER (WHERE w.status = 'VERIFIED') AS warehouses,
                                  coalesce(sum(w.rating_average * w.rating_count) / nullif(sum(w.rating_count), 0), 0) AS rating,
                                  sum(w.rating_count) AS reviews
                                  FROM warehouses w GROUP BY w.city)
                SELECT w.city, w.warehouses, coalesce(s.zones, 0) AS zones, coalesce(s.held_today, 0) AS held_today,
                       coalesce(m.collected, 0) AS collected, w.rating, w.reviews
                  FROM places w LEFT JOIN space s ON s.city = w.city LEFT JOIN money m ON m.city = w.city
                 WHERE w.warehouses > 0 OR m.city IS NOT NULL
                ORDER BY collected DESC, w.city""".formatted(OFFERED, HOLDS, LOCAL);
        return jdbc.query(sql, Map.of("today", today, "since", since, "test", test), (rs, i) -> new City(
                rs.getString("city"), rs.getInt("warehouses"), rs.getInt("zones"), rs.getInt("held_today"),
                rs.getBigDecimal("collected"), rs.getBigDecimal("rating"), rs.getInt("reviews")));
    }

    public Totals totals() {
        return jdbc.queryForObject("""
                SELECT u.customers, u.owners, u.suspended, w.warehouses, w.live, b.bookings, b.active
                  FROM (SELECT count(*) FILTER (WHERE role = 'CUSTOMER') AS customers, count(*) FILTER (WHERE role = 'OWNER') AS owners,
                               count(*) FILTER (WHERE status = 'SUSPENDED' AND role <> 'ADMIN') AS suspended FROM users) u,
                       (SELECT count(*) AS warehouses, count(*) FILTER (WHERE status = 'VERIFIED') AS live FROM warehouses) w,
                       (SELECT count(*) AS bookings, count(*) FILTER (WHERE status IN
                               ('REQUESTED', 'OWNER_APPROVED', 'PAYMENT_PENDING', 'CONFIRMED')) AS active FROM bookings) b
                """, Map.of(), (rs, i) -> new Totals(rs.getInt("customers"), rs.getInt("owners"), rs.getInt("suspended"),
                rs.getInt("warehouses"), rs.getInt("live"), rs.getInt("bookings"), rs.getInt("active")));
    }

    /** What is in each administrator queue. Must select exactly what those pages list. */
    public Waiting waiting() {
        return jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM warehouses WHERE status = 'PENDING_VERIFICATION') AS listings,
                  (SELECT count(*) FROM warehouses w WHERE w.status = 'VERIFIED' AND EXISTS
                      (SELECT 1 FROM warehouse_media m WHERE m.warehouse_id = w.id AND NOT m.approved)) AS new_photos,
                  (SELECT count(*) FROM disputes WHERE status IN ('OPEN', 'UNDER_REVIEW')) AS disputes,
                  (SELECT count(*) FROM bookings b WHERE b.status = 'REFUND_PENDING' AND NOT EXISTS
                      (SELECT 1 FROM refunds r JOIN payments p ON p.id = r.payment_id
                        WHERE p.booking_id = b.id AND r.cause = 'CANCELLATION')) AS refunds,
                  (SELECT count(*) FROM refunds WHERE status = 'FAILED') AS stuck,
                  (SELECT count(*) FROM reviews WHERE status = 'PUBLISHED' AND reported_at IS NOT NULL) AS reviews
                """, Map.of(), (rs, i) -> new Waiting(rs.getInt("listings"), rs.getInt("new_photos"),
                rs.getInt("disputes"), rs.getInt("refunds"), rs.getInt("stuck"), rs.getInt("reviews")));
    }

    // ---- audit log --------------------------------------------------------------

    /**
     * @param who     part of a name, email or booking reference; blank for everyone
     * @param prefixes the first letters of the actions wanted; empty for all
     * @param limit   how many to return; ask for one more than a page to know if there is another
     */
    public List<Entry> audit(String who, List<String> prefixes, LocalDate from, LocalDate to, int offset, int limit) {
        List<String> where = new ArrayList<>(List.of("TRUE"));
        MapSqlParameterSource p = new MapSqlParameterSource("offset", offset).addValue("limit", limit);
        if (who != null && !who.isBlank()) {
            where.add("(u.email ILIKE :who OR u.full_name ILIKE :who OR b.reference ILIKE :who OR w.name ILIKE :who"
                    + " OR t.email ILIKE :who OR t.full_name ILIKE :who)");
            p.addValue("who", AdminUserDao.like(who));
        }
        if (!prefixes.isEmpty()) {
            where.add("(" + String.join(" OR ", prefixes.stream().map(x -> {
                String name = "a" + p.getValues().size();
                p.addValue(name, x.replace("_", "\\_") + "%");
                return "a.action LIKE :" + name;
            }).toList()) + ")");
        }
        if (from != null) {
            where.add("a.created_at >= CAST(:from AS date)" + LOCAL);
            p.addValue("from", from);
        }
        if (to != null) {
            where.add("a.created_at < CAST(:until AS date)" + LOCAL);
            p.addValue("until", to.plusDays(1));
        }
        return entries(where, p);
    }

    /** What was done by this account or to it, newest first. Sign-ins would bury the rest. */
    public List<Entry> auditFor(Long userId, int limit) {
        return entries(List.of("(a.actor_id = :user OR (a.entity_type = 'User' AND a.entity_id = :user))", "a.action <> 'LOGIN'"),
                new MapSqlParameterSource("user", userId).addValue("offset", 0).addValue("limit", limit));
    }

    private List<Entry> entries(List<String> where, MapSqlParameterSource p) {
        String sql = """
                SELECT a.created_at, u.full_name, u.email, a.action, a.details::text AS details, a.ip_address,
                       a.entity_type, a.entity_id, b.reference, w.id AS warehouse, w.name, z.code, t.email AS target
                  FROM audit_logs a
                  LEFT JOIN users u ON u.id = a.actor_id
                  LEFT JOIN bookings b ON a.entity_type = 'Booking' AND b.id = a.entity_id
                  LEFT JOIN warehouse_zones z ON a.entity_type = 'WarehouseZone' AND z.id = a.entity_id
                  LEFT JOIN warehouse_documents d ON a.entity_type = 'WarehouseDocument' AND d.id = a.entity_id
                  LEFT JOIN warehouses w ON w.id = CASE a.entity_type WHEN 'Warehouse' THEN a.entity_id
                                                     ELSE coalesce(z.warehouse_id, d.warehouse_id) END
                  LEFT JOIN users t ON a.entity_type = 'User' AND t.id = a.entity_id
                 WHERE\s""" + String.join(" AND ", where)
                + " ORDER BY a.created_at DESC, a.id DESC LIMIT :limit OFFSET :offset";
        return jdbc.query(sql, p, (rs, i) -> {
            String reference = rs.getString("reference");
            String warehouse = rs.getString("name");
            String zone = rs.getString("code");
            String type = rs.getString("entity_type");
            String subject = reference != null ? "Booking " + reference
                    : zone != null ? warehouse + ", zone " + zone
                    : warehouse != null ? warehouse
                    : rs.getString("target") != null ? rs.getString("target")
                    : type == null ? "" : type + " " + rs.getLong("entity_id") + " (since removed)";
            String link = reference != null ? "/bookings/" + reference
                    : warehouse != null ? "/admin/verification/" + rs.getLong("warehouse")
                    : rs.getString("target") != null ? "/admin/users/" + rs.getLong("entity_id") : null;
            return new Entry(rs.getTimestamp("created_at").toInstant(), rs.getString("full_name"),
                    rs.getString("email"), rs.getString("action"), subject, link, rs.getString("details"),
                    rs.getString("ip_address"));
        });
    }
}
