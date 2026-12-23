package dev.slotspace.repository.report;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Growth, where listings are, how reviews are going, and accounts worth a look. */
@Repository
public class PlatformReportDao {

    public record Growth(LocalDate month, int customers, int owners, int listings) {}

    public record Place(String city, String state, int live, int waiting, int other, BigDecimal area) {}

    public record Kind(String type, int live, int all, BigDecimal area, BigDecimal middleRate) {}

    /** @param hours the middle time from sending a listing to a decision, or null if there was none */
    public record Verification(int sent, int approved, int changes, int rejected, int suspended, Double hours) {}

    /** @param userId who it is about, or null when it is not one account */
    public record Signal(Long userId, String who, String what, String link, Instant last) {}

    public record PaymentRow(String reference, String customer, String warehouse, String owner, BigDecimal amount,
                             BigDecimal refunded, String status, boolean test, String providerId, Instant paid) {}

    private static final String LOCAL = " AT TIME ZONE 'Asia/Kolkata'";

    private final NamedParameterJdbcTemplate jdbc;

    public PlatformReportDao(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Growth> growth(int months) {
        return jdbc.query("""
                WITH m AS (SELECT generate_series(date_trunc('month', now()%1$s) - make_interval(months => :back),
                                                  date_trunc('month', now()%1$s), interval '1 month') AS month)
                SELECT m.month::date AS month,
                  (SELECT count(*) FROM users u WHERE u.role = 'CUSTOMER' AND date_trunc('month', u.created_at%1$s) = m.month) AS customers,
                  (SELECT count(*) FROM users u WHERE u.role = 'OWNER' AND date_trunc('month', u.created_at%1$s) = m.month) AS owners,
                  (SELECT count(*) FROM warehouses w WHERE date_trunc('month', w.created_at%1$s) = m.month) AS listings
                FROM m ORDER BY m.month""".formatted(LOCAL), Map.of("back", months - 1), (rs, i) -> new Growth(
                rs.getObject("month", LocalDate.class), rs.getInt("customers"), rs.getInt("owners"), rs.getInt("listings")));
    }

    public List<Place> places() {
        return jdbc.query("""
                SELECT city, state, count(*) FILTER (WHERE status = 'VERIFIED') AS live,
                       count(*) FILTER (WHERE status = 'PENDING_VERIFICATION') AS waiting,
                       count(*) FILTER (WHERE status NOT IN ('VERIFIED', 'PENDING_VERIFICATION')) AS other,
                       coalesce(sum(usable_area_sqft) FILTER (WHERE status = 'VERIFIED'), 0) AS area
                  FROM warehouses GROUP BY city, state ORDER BY live DESC, city""", (rs, i) -> new Place(rs.getString("city"),
                rs.getString("state"), rs.getInt("live"), rs.getInt("waiting"), rs.getInt("other"), rs.getBigDecimal("area")));
    }

    public List<Kind> kinds() {
        return jdbc.query("""
                SELECT w.warehouse_type, count(DISTINCT w.id) FILTER (WHERE w.status = 'VERIFIED') AS live, count(DISTINCT w.id) AS every,
                       coalesce(sum(z.usable_area_sqft) FILTER (WHERE w.status = 'VERIFIED' AND z.status = 'ACTIVE'), 0) AS area,
                       percentile_cont(0.5) WITHIN GROUP (ORDER BY z.price_per_sqft_month)
                         FILTER (WHERE w.status = 'VERIFIED' AND z.status = 'ACTIVE') AS rate
                  FROM warehouses w LEFT JOIN warehouse_zones z ON z.warehouse_id = w.id
                 GROUP BY w.warehouse_type ORDER BY live DESC, w.warehouse_type""", (rs, i) -> {
            Object rate = rs.getObject("rate");
            return new Kind(rs.getString("warehouse_type"), rs.getInt("live"), rs.getInt("every"), rs.getBigDecimal("area"),
                    rate == null ? null : BigDecimal.valueOf(((Number) rate).doubleValue()));
        });
    }

    public Verification verification(LocalDate since) {
        return jdbc.queryForObject("""
                WITH a AS (SELECT * FROM audit_logs WHERE entity_type = 'Warehouse' AND created_at >= CAST(:since AS date)%1$s),
                     d AS (SELECT x.created_at, (SELECT max(s.created_at) FROM audit_logs s WHERE s.entity_type = 'Warehouse'
                                   AND s.entity_id = x.entity_id AND s.action = 'WAREHOUSE_SUBMITTED' AND s.created_at < x.created_at) AS sent
                             FROM a x WHERE x.action IN ('WAREHOUSE_APPROVE', 'WAREHOUSE_REQUEST_CHANGES', 'WAREHOUSE_REJECT'))
                SELECT count(*) FILTER (WHERE action = 'WAREHOUSE_SUBMITTED') AS sent,
                       count(*) FILTER (WHERE action = 'WAREHOUSE_APPROVE') AS approved,
                       count(*) FILTER (WHERE action = 'WAREHOUSE_REQUEST_CHANGES') AS changes,
                       count(*) FILTER (WHERE action = 'WAREHOUSE_REJECT') AS rejected,
                       count(*) FILTER (WHERE action = 'WAREHOUSE_SUSPEND') AS suspended,
                       (SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM created_at - sent) / 3600)
                          FROM d WHERE sent IS NOT NULL) AS hours
                  FROM a""".formatted(LOCAL), Map.of("since", since), (rs, i) -> new Verification(rs.getInt("sent"),
                rs.getInt("approved"), rs.getInt("changes"), rs.getInt("rejected"), rs.getInt("suspended"),
                (Double) rs.getObject("hours")));
    }

    public List<PaymentRow> payments(LocalDate from, LocalDate to, int limit) {
        return jdbc.query("""
                SELECT b.reference, c.email AS customer, w.name, o.email AS owner, p.amount, p.status, p.test_mode, p.provider_payment_id,
                       p.paid_at, coalesce((SELECT sum(r.amount) FROM refunds r WHERE r.payment_id = p.id AND r.status = 'PROCESSED'), 0) AS refunded
                  FROM payments p JOIN bookings b ON b.id = p.booking_id JOIN users c ON c.id = b.customer_id
                  JOIN warehouses w ON w.id = b.warehouse_id JOIN users o ON o.id = w.owner_id
                 WHERE p.paid_at >= CAST(:from AS date)%1$s AND p.paid_at < CAST(:until AS date)%1$s
                 ORDER BY p.paid_at, p.id LIMIT :limit""".formatted(LOCAL),
                Map.of("from", from, "until", to.plusDays(1), "limit", limit), (rs, i) -> new PaymentRow(rs.getString("reference"),
                        rs.getString("customer"), rs.getString("name"), rs.getString("owner"), rs.getBigDecimal("amount"),
                        rs.getBigDecimal("refunded"), rs.getString("status"), rs.getBoolean("test_mode"),
                        rs.getString("provider_payment_id"), rs.getTimestamp("paid_at").toInstant()));
    }

    // ---- worth a look ------------------------------------------------------------

    /** Sign-ins stopped after too many wrong passwords. The address tried may belong to nobody. */
    public List<Signal> stoppedSignIns(int days, int limit) {
        return signals("""
                SELECT NULL::bigint AS id, coalesce(a.details ->> 'email', a.ip_address, 'unknown') AS who,
                       'Stopped ' || count(*) || CASE count(*) WHEN 1 THEN ' time' ELSE ' times' END || ' after wrong passwords, from '
                         || count(DISTINCT a.ip_address) || CASE count(DISTINCT a.ip_address) WHEN 1 THEN ' network address' ELSE ' network addresses' END AS what,
                       NULL AS link, max(a.created_at) AS last
                  FROM audit_logs a WHERE a.action = 'LOGIN_BLOCKED' AND a.created_at > now() - make_interval(days => :days)
                 GROUP BY 2 ORDER BY count(*) DESC, last DESC LIMIT :limit""", days, limit);
    }

    /** Customers who hold space and then do not pay for it. */
    public List<Signal> unpaidHolders(int days, int limit) {
        return signals("""
                SELECT u.id, u.full_name AS who, count(*) FILTER (WHERE b.status = 'EXPIRED') || ' of ' || count(*)
                         || ' accepted bookings were never paid for' AS what, NULL AS link, max(b.created_at) AS last
                  FROM bookings b JOIN users u ON u.id = b.customer_id
                 WHERE b.created_at > now() - make_interval(days => :days) AND b.owner_decision_at IS NOT NULL AND b.status <> 'REJECTED'
                 GROUP BY u.id, u.full_name
                HAVING count(*) FILTER (WHERE b.status = 'EXPIRED') >= 3
                   AND count(*) FILTER (WHERE b.status = 'EXPIRED') * 2 >= count(*)
                 ORDER BY count(*) FILTER (WHERE b.status = 'EXPIRED') DESC, u.id LIMIT :limit""", days, limit);
    }

    /** Anyone on either side of several disputes. */
    public List<Signal> disputed(int days, int limit) {
        return signals("""
                SELECT u.id, u.full_name AS who, count(DISTINCT d.id) || ' disputes on their bookings' AS what, NULL AS link, max(d.created_at) AS last
                  FROM disputes d JOIN bookings b ON b.id = d.booking_id JOIN warehouses w ON w.id = b.warehouse_id
                  JOIN users u ON u.id IN (b.customer_id, w.owner_id)
                 WHERE d.created_at > now() - make_interval(days => :days)
                 GROUP BY u.id, u.full_name HAVING count(DISTINCT d.id) >= 3 ORDER BY count(DISTINCT d.id) DESC, u.id LIMIT :limit""", days, limit);
    }

    /** The same photograph or document under two owners. */
    public List<Signal> sharedFiles(int limit) {
        return signals("""
                WITH f AS (SELECT content_hash AS h, warehouse_id, 'photo' AS kind, created_at FROM warehouse_media WHERE content_hash IS NOT NULL
                           UNION ALL SELECT content_hash, warehouse_id, 'document', created_at FROM warehouse_documents WHERE content_hash IS NOT NULL)
                SELECT u.id, w.name AS who, 'Has the same ' || min(f.kind) || ' as another owner''s listing' AS what,
                       '/admin/verification/' || w.id AS link, max(f.created_at) AS last
                  FROM f JOIN warehouses w ON w.id = f.warehouse_id JOIN users u ON u.id = w.owner_id
                 WHERE EXISTS (SELECT 1 FROM f g JOIN warehouses v ON v.id = g.warehouse_id WHERE g.h = f.h AND v.owner_id <> w.owner_id)
                 GROUP BY u.id, w.id, w.name ORDER BY last DESC LIMIT :limit""", 0, limit);
    }

    public List<Signal> sharedPhones(int limit) {
        return signals("""
                WITH p AS (SELECT id, full_name, created_at, right(regexp_replace(phone, '\\D', '', 'g'), 10) AS n FROM users WHERE phone IS NOT NULL)
                SELECT p.id, p.full_name AS who, 'Has the same phone number as ' || (SELECT count(*) - 1 FROM p q WHERE q.n = p.n)
                         || CASE (SELECT count(*) - 1 FROM p q WHERE q.n = p.n) WHEN 1 THEN ' other account' ELSE ' other accounts' END AS what,
                       NULL AS link, p.created_at AS last
                  FROM p WHERE length(p.n) = 10 AND EXISTS (SELECT 1 FROM p q WHERE q.n = p.n AND q.id <> p.id)
                 ORDER BY p.n, p.id LIMIT :limit""", 0, limit);
    }

    private List<Signal> signals(String sql, int days, int limit) {
        return jdbc.query(sql, Map.of("days", days, "limit", limit), (rs, i) -> {
            long id = rs.getLong("id");
            Long user = rs.wasNull() ? null : id;
            String link = rs.getString("link");
            return new Signal(user, rs.getString("who"), rs.getString("what"),
                    link != null ? link : user != null ? "/admin/users/" + user : null, rs.getTimestamp("last").toInstant());
        });
    }
}
