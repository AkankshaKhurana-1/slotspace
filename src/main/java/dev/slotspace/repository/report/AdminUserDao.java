package dev.slotspace.repository.report;

import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.UserStatus;
import dev.slotspace.domain.enums.WarehouseStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Accounts as administrators look them up, and what each one is part of. */
@Repository
public class AdminUserDao {

    public record Row(Long id, String name, String email, String company, Role role, UserStatus status,
                      Instant joined, Instant lastSignIn, int listings, int bookings) {}

    public record Found(List<Row> rows, int total) {}

    /** @param withOwner taken down only because the account was suspended */
    public record Listing(Long id, String name, String city, WarehouseStatus status, boolean withOwner) {}

    public record Stay(String reference, String warehouse, String otherParty, BookingStatus status,
                       LocalDate from, LocalDate to, BigDecimal amount) {}

    /** @param unpaid requested, or accepted and not paid for */
    public record Counts(int unpaid, int confirmed, int all, int openDisputes, int live) {}

    /** Every booking the account is on, as the customer or as the owner. */
    private static final String MINE = """
             FROM bookings b JOIN warehouses w ON w.id = b.warehouse_id
            WHERE (b.customer_id = :id OR w.owner_id = :id)""";

    private final NamedParameterJdbcTemplate jdbc;

    public AdminUserDao(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @param q part of a name, email, phone number or company; blank for everyone */
    public Found search(String q, Role role, UserStatus status, int offset, int limit) {
        List<String> where = new ArrayList<>(List.of("TRUE"));
        MapSqlParameterSource p = new MapSqlParameterSource("offset", offset).addValue("limit", limit);
        if (q != null && !q.isBlank()) {
            String digits = q.replaceAll("\\D", "");
            where.add("(u.email ILIKE :q OR u.full_name ILIKE :q OR o.company_name ILIKE :q"
                    // People type phone numbers with and without the spaces.
                    + (digits.length() >= 4 && q.matches("[\\d\\s()+.-]+")
                            ? " OR regexp_replace(u.phone, '\\D', '', 'g') LIKE :digits)" : ")"));
            p.addValue("q", like(q)).addValue("digits", "%" + digits + "%");
        }
        if (role != null) {
            where.add("u.role = :role");
            p.addValue("role", role.name());
        }
        if (status != null) {
            where.add("u.status = :status");
            p.addValue("status", status.name());
        }
        String from = " FROM users u LEFT JOIN owner_profiles o ON o.user_id = u.id WHERE "
                + String.join(" AND ", where);
        Integer total = jdbc.queryForObject("SELECT count(*)" + from, p, Integer.class);
        List<Row> rows = jdbc.query("""
                SELECT u.id, u.full_name, u.email, o.company_name, u.role, u.status, u.created_at, u.last_login_at,
                       (SELECT count(*) FROM warehouses w WHERE w.owner_id = u.id) AS listings,
                       (SELECT count(*) FROM bookings b JOIN warehouses w ON w.id = b.warehouse_id
                         WHERE b.customer_id = u.id OR w.owner_id = u.id) AS bookings"""
                + from + " ORDER BY u.created_at DESC, u.id DESC LIMIT :limit OFFSET :offset", p, (rs, i) -> new Row(
                rs.getLong("id"), rs.getString("full_name"), rs.getString("email"), rs.getString("company_name"),
                Role.valueOf(rs.getString("role")), UserStatus.valueOf(rs.getString("status")),
                at(rs, "created_at"), at(rs, "last_login_at"), rs.getInt("listings"), rs.getInt("bookings")));
        return new Found(rows, total == null ? 0 : total);
    }

    public Counts counts(Long userId) {
        return jdbc.queryForObject("""
                SELECT count(*) FILTER (WHERE b.status IN ('REQUESTED', 'OWNER_APPROVED', 'PAYMENT_PENDING')) AS unpaid,
                       count(*) FILTER (WHERE b.status = 'CONFIRMED') AS confirmed, count(*) AS every,
                       (SELECT count(*) FROM warehouses x WHERE x.owner_id = :id AND x.status = 'VERIFIED') AS live,
                       (SELECT count(*) FROM disputes d JOIN bookings y ON y.id = d.booking_id
                          JOIN warehouses x ON x.id = y.warehouse_id
                         WHERE d.status IN ('OPEN', 'UNDER_REVIEW') AND (y.customer_id = :id OR x.owner_id = :id)) AS disputes
                """ + MINE, Map.of("id", userId), (rs, i) -> new Counts(rs.getInt("unpaid"),
                rs.getInt("confirmed"), rs.getInt("every"), rs.getInt("disputes"), rs.getInt("live")));
    }

    /** Bookings still to be settled first, then the newest. */
    public List<Stay> stays(Long userId, int limit) {
        return jdbc.query("""
                SELECT b.reference, w.name, b.status, b.start_date, b.end_date, b.price_total,
                       CASE WHEN b.customer_id = :id THEN o.full_name ELSE c.full_name END AS other
                  FROM bookings b JOIN warehouses w ON w.id = b.warehouse_id
                  JOIN users c ON c.id = b.customer_id JOIN users o ON o.id = w.owner_id
                 WHERE b.customer_id = :id OR w.owner_id = :id
                 ORDER BY (b.status IN ('REQUESTED', 'OWNER_APPROVED', 'PAYMENT_PENDING', 'CONFIRMED', 'REFUND_PENDING')) DESC,
                          b.created_at DESC, b.id DESC LIMIT :limit""", Map.of("id", userId, "limit", limit),
                (rs, i) -> new Stay(rs.getString("reference"), rs.getString("name"), rs.getString("other"),
                        BookingStatus.valueOf(rs.getString("status")), rs.getObject("start_date", LocalDate.class),
                        rs.getObject("end_date", LocalDate.class), rs.getBigDecimal("price_total")));
    }

    public List<Listing> listings(Long ownerId) {
        return jdbc.query("""
                SELECT id, name, city, status, suspended_with_owner FROM warehouses
                 WHERE owner_id = :id ORDER BY created_at DESC, id DESC""", Map.of("id", ownerId),
                (rs, i) -> new Listing(rs.getLong("id"), rs.getString("name"), rs.getString("city"),
                        WarehouseStatus.valueOf(rs.getString("status")), rs.getBoolean("suspended_with_owner")));
    }

    /** Matches the text itself: a % or _ in it is not a wildcard. */
    public static String like(String text) {
        return "%" + text.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    private static Instant at(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toInstant();
    }
}
