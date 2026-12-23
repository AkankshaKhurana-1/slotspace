package dev.slotspace.repository.report;

import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.service.feedback.DisputeService;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * What owners have earned and been sent. Worked out from payments, refunds and
 * recorded transfers every time, so there is no separate balance to drift.
 */
@Repository
public class PayoutDao {

    /**
     * @param due  settled earnings less what has been sent; negative when a refund came after the transfer
     * @param held earnings that are not settled yet
     */
    public record Balance(Long ownerId, String name, String company, String email, String payoutReference,
                          BigDecimal kept, BigDecimal commission, BigDecimal held, BigDecimal sent, BigDecimal due) {}

    /** @param waiting why it is not settled yet, or null when it is */
    public record Earning(String reference, String warehouse, BookingStatus status, LocalDate from, LocalDate to,
                          BigDecimal kept, BigDecimal percent, BigDecimal commission, BigDecimal share, String waiting) {}

    public record Payout(Long id, BigDecimal amount, LocalDate paidOn, String reference, String note, String by,
                         Instant recorded, Instant voided, String voidReason) {}

    /** One row for each payment that arrived. The dispute window has to close before a finished stay is settled. */
    private static final String EARNED = """
            WITH earned AS (
              SELECT x.*, round(x.kept * x.percent / 100, 2) AS commission, x.kept - round(x.kept * x.percent / 100, 2) AS share
                FROM (SELECT w.owner_id, b.id, b.reference, w.name AS warehouse, b.status, b.start_date, b.end_date,
                             p.amount - coalesce((SELECT sum(r.amount) FROM refunds r
                                                   WHERE r.payment_id = p.id AND r.status = 'PROCESSED'), 0) AS kept,
                             coalesce(b.commission_percent, 0) AS percent,
                             CASE WHEN EXISTS (SELECT 1 FROM disputes d WHERE d.booking_id = b.id
                                                  AND d.status IN ('OPEN', 'UNDER_REVIEW')) THEN 'A dispute is open'
                                  WHEN b.status = 'REFUND_PENDING' OR EXISTS (SELECT 1 FROM refunds r WHERE r.payment_id = p.id
                                                  AND r.status IN ('PENDING', 'FAILED')) THEN 'A refund is not finished'
                                  WHEN b.status IN ('REFUNDED', 'CANCELLED') THEN NULL
                                  WHEN b.status <> 'COMPLETED' THEN 'The stay is not over'
                                  WHEN b.end_date + %d >= (now() AT TIME ZONE 'Asia/Kolkata')::date THEN 'The customer can still open a dispute'
                             END AS waiting
                        FROM payments p JOIN bookings b ON b.id = p.booking_id JOIN warehouses w ON w.id = b.warehouse_id
                       WHERE p.paid_at IS NOT NULL AND p.test_mode = :test) x)
            """.formatted(DisputeService.DAYS_AFTER_STAY);

    private static final String BALANCES = EARNED + """
            , e AS (SELECT owner_id, sum(kept) AS kept, sum(commission) AS commission,
                           coalesce(sum(share) FILTER (WHERE waiting IS NOT NULL), 0) AS held,
                           coalesce(sum(share) FILTER (WHERE waiting IS NULL), 0) AS settled FROM earned GROUP BY owner_id),
              s AS (SELECT owner_id, sum(amount) AS sent FROM owner_payouts WHERE voided_at IS NULL AND NOT :test GROUP BY owner_id)
            SELECT u.id, u.full_name, u.email, o.company_name, o.payout_reference, coalesce(e.kept, 0) AS kept,
                   coalesce(e.commission, 0) AS commission, coalesce(e.held, 0) AS held, coalesce(s.sent, 0) AS sent,
                   coalesce(e.settled, 0) - coalesce(s.sent, 0) AS due
              FROM users u LEFT JOIN owner_profiles o ON o.user_id = u.id
              LEFT JOIN e ON e.owner_id = u.id LEFT JOIN s ON s.owner_id = u.id
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public PayoutDao(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Every owner with money in or out, the largest amount due first. */
    public List<Balance> balances(boolean test) {
        return balances(BALANCES + " WHERE e.owner_id IS NOT NULL OR s.owner_id IS NOT NULL ORDER BY due DESC, u.id",
                Map.of("test", test));
    }

    public Balance balance(Long ownerId, boolean test) {
        return balances(BALANCES + " WHERE u.id = :owner AND u.role = 'OWNER'", Map.of("test", test, "owner", ownerId))
                .stream().findFirst().orElse(null);
    }

    private List<Balance> balances(String sql, Map<String, ?> p) {
        return jdbc.query(sql, p, (rs, i) -> new Balance(rs.getLong("id"), rs.getString("full_name"),
                rs.getString("company_name"), rs.getString("email"), rs.getString("payout_reference"),
                rs.getBigDecimal("kept"), rs.getBigDecimal("commission"), rs.getBigDecimal("held"),
                rs.getBigDecimal("sent"), rs.getBigDecimal("due")));
    }

    public List<Earning> earnings(Long ownerId, boolean test, int limit) {
        return jdbc.query(EARNED + "SELECT * FROM earned WHERE owner_id = :owner ORDER BY end_date DESC, id DESC LIMIT :limit",
                Map.of("owner", ownerId, "test", test, "limit", limit), (rs, i) -> new Earning(rs.getString("reference"),
                        rs.getString("warehouse"), BookingStatus.valueOf(rs.getString("status")),
                        rs.getObject("start_date", LocalDate.class), rs.getObject("end_date", LocalDate.class),
                        rs.getBigDecimal("kept"), rs.getBigDecimal("percent"), rs.getBigDecimal("commission"),
                        rs.getBigDecimal("share"), rs.getString("waiting")));
    }

    /** @param ownerId null for everyone's */
    public List<Payout> payouts(Long ownerId, int limit) {
        return jdbc.query("""
                SELECT p.*, u.full_name FROM owner_payouts p LEFT JOIN users u ON u.id = p.recorded_by
                 WHERE CAST(:owner AS bigint) IS NULL OR p.owner_id = :owner ORDER BY p.created_at DESC, p.id DESC LIMIT :limit""",
                new MapSqlParameterSource("owner", ownerId).addValue("limit", limit), (rs, i) -> new Payout(rs.getLong("id"),
                        rs.getBigDecimal("amount"), rs.getObject("paid_on", LocalDate.class), rs.getString("reference"),
                        rs.getString("note"), rs.getString("full_name"), rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("voided_at") == null ? null : rs.getTimestamp("voided_at").toInstant(),
                        rs.getString("void_reason")));
    }

    public boolean referenceUsed(String reference) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM owner_payouts WHERE lower(reference) = lower(:r) AND voided_at IS NULL)""",
                Map.of("r", reference), Boolean.class));
    }

    public void add(Long ownerId, BigDecimal amount, LocalDate paidOn, String reference, String note, Long adminId) {
        jdbc.update("""
                INSERT INTO owner_payouts (owner_id, amount, paid_on, reference, note, recorded_by)
                VALUES (:owner, :amount, :on, :reference, :note, :by)""",
                new MapSqlParameterSource("owner", ownerId).addValue("amount", amount).addValue("on", paidOn)
                        .addValue("reference", reference).addValue("note", note).addValue("by", adminId));
    }

    /** @return the amount, or null if it is not this owner's or was voided before */
    public BigDecimal voidOne(Long payoutId, Long ownerId, String reason, Long adminId) {
        return jdbc.query("""
                UPDATE owner_payouts SET voided_at = now(), voided_by = :by, void_reason = :why
                 WHERE id = :id AND owner_id = :owner AND voided_at IS NULL RETURNING amount""",
                Map.of("id", payoutId, "owner", ownerId, "why", reason, "by", adminId),
                rs -> rs.next() ? rs.getBigDecimal(1) : null);
    }
}
