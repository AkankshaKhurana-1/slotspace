package dev.slotspace.repository.report;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Figures for one owner, counted from the records every time they are asked for.
 * Everything comes back per zone, so totals, charts and the zone table are sums
 * of the same rows. Months and days are Indian ones, and test and real payments
 * are never added together.
 */
@Repository
public class OwnerReportDao {

    /** @param onOffer active, on a listing that has been verified */
    public record Zone(Long id, String code, String name, String warehouse, BigDecimal areaSqft, boolean onOffer) {}

    /** Zone-days. @param closed closed by the owner and not booked */
    public record Days(Long zoneId, LocalDate from, long offered, long held, long closed) {}

    public record Activity(Long zoneId, LocalDate month, int requested, int confirmed,
                           BigDecimal collected, BigDecimal refunded) {}

    /** What became of a request. Every request is exactly one of these. */
    public enum Outcome { BOOKED, WAITING_FOR_OWNER, WAITING_FOR_PAYMENT, DECLINED, UNPAID, CANCELLED }

    private static final String LOCAL = " AT TIME ZONE 'Asia/Kolkata'";
    /** The same statuses the database itself treats as occupying a zone. */
    private static final String HOLDS = "('OWNER_APPROVED','PAYMENT_PENDING','CONFIRMED','COMPLETED')";
    private static final String MINE = " w.owner_id = :owner AND (CAST(:warehouse AS bigint) IS NULL OR w.id = :warehouse) ";

    private final NamedParameterJdbcTemplate jdbc;

    public OwnerReportDao(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static MapSqlParameterSource of(Long ownerId, Long warehouseId) {
        return new MapSqlParameterSource("owner", ownerId).addValue("warehouse", warehouseId);
    }

    public List<Zone> zones(Long ownerId, Long warehouseId) {
        return jdbc.query("""
                SELECT z.id, z.code, z.name, w.name AS warehouse, z.usable_area_sqft,
                       z.status = 'ACTIVE' AND w.verified_at IS NOT NULL AS on_offer
                  FROM warehouse_zones z JOIN warehouses w ON w.id = z.warehouse_id
                 WHERE""" + MINE + "ORDER BY w.name, z.code", of(ownerId, warehouseId), (rs, i) -> new Zone(
                rs.getLong("id"), rs.getString("code"), rs.getString("name"), rs.getString("warehouse"),
                rs.getBigDecimal("usable_area_sqft"), rs.getBoolean("on_offer")));
    }

    /** Month by month. A zone counts from the day it was added, or first booked. */
    public List<Days> monthsHeld(Long ownerId, Long warehouseId, LocalDate from, LocalDate to) {
        return held(of(ownerId, warehouseId), "w.verified_at IS NOT NULL", "date_trunc('month', d.day)::date", from, to);
    }

    /** Week by week from a day, for what customers can book now. */
    public List<Days> weeksAhead(Long ownerId, Long warehouseId, LocalDate from, int weeks) {
        return held(of(ownerId, warehouseId), "w.status = 'VERIFIED'",
                "CAST(:from AS date) + (d.day - CAST(:from AS date)) / 7 * 7", from, from.plusDays(weeks * 7L - 1));
    }

    private List<Days> held(MapSqlParameterSource p, String which, String bucket, LocalDate from, LocalDate to) {
        String sql = """
                WITH z AS (
                    SELECT z.id, least((z.created_at%1$s)::date,
                             (SELECT min(b.start_date) FROM bookings b WHERE b.zone_id = z.id AND b.status IN %2$s)) AS since
                      FROM warehouse_zones z JOIN warehouses w ON w.id = z.warehouse_id
                     WHERE z.status = 'ACTIVE' AND %3$s AND %4$s),
                     d AS (SELECT g::date AS day FROM generate_series(CAST(:from AS date), CAST(:to AS date), interval '1 day') g),
                     each AS (
                    SELECT z.id, %5$s AS bucket,
                           EXISTS (SELECT 1 FROM bookings b WHERE b.zone_id = z.id AND b.status IN %2$s
                                      AND d.day BETWEEN b.start_date AND b.end_date) AS held,
                           EXISTS (SELECT 1 FROM zone_blackouts o WHERE o.zone_id = z.id
                                      AND d.day BETWEEN o.start_date AND o.end_date) AS closed
                      FROM z JOIN d ON d.day >= z.since)
                SELECT id, bucket, count(*) AS offered, count(*) FILTER (WHERE held) AS held,
                       count(*) FILTER (WHERE closed AND NOT held) AS closed
                  FROM each GROUP BY id, bucket""".formatted(LOCAL, HOLDS, which, MINE, bucket);
        return jdbc.query(sql, p.addValue("from", from).addValue("to", to), (rs, i) -> new Days(rs.getLong("id"),
                rs.getObject("bucket", LocalDate.class), rs.getLong("offered"), rs.getLong("held"), rs.getLong("closed")));
    }

    /** Requests by the month they were made, bookings by the month they were paid for, money by the day it moved. */
    public List<Activity> activity(Long ownerId, Long warehouseId, LocalDate since, boolean test) {
        String sql = """
                WITH mine AS (SELECT b.* FROM bookings b JOIN warehouses w ON w.id = b.warehouse_id WHERE %2$s),
                     happened AS (
                    SELECT zone_id, created_at AS at, 1 AS requested, 0 AS confirmed, 0::numeric AS collected, 0::numeric AS refunded
                      FROM mine
                    UNION ALL SELECT zone_id, confirmed_at, 0, 1, 0, 0 FROM mine WHERE confirmed_at IS NOT NULL
                    UNION ALL SELECT m.zone_id, p.paid_at, 0, 0, p.amount, 0
                      FROM mine m JOIN payments p ON p.booking_id = m.id
                     WHERE p.test_mode = :test AND p.paid_at IS NOT NULL
                    UNION ALL SELECT m.zone_id, r.processed_at, 0, 0, 0, r.amount
                      FROM mine m JOIN payments p ON p.booking_id = m.id JOIN refunds r ON r.payment_id = p.id
                     WHERE p.test_mode = :test AND r.status = 'PROCESSED')
                SELECT zone_id, date_trunc('month', at%1$s)::date AS month, sum(requested) AS requested,
                       sum(confirmed) AS confirmed, sum(collected) AS collected, sum(refunded) AS refunded
                  FROM happened WHERE (at%1$s)::date >= CAST(:since AS date)
                 GROUP BY 1, 2""".formatted(LOCAL, MINE);
        return jdbc.query(sql, of(ownerId, warehouseId).addValue("since", since).addValue("test", test), (rs, i) ->
                new Activity(rs.getLong("zone_id"), rs.getObject("month", LocalDate.class), rs.getInt("requested"),
                        rs.getInt("confirmed"), rs.getBigDecimal("collected"), rs.getBigDecimal("refunded")));
    }

    /** What has become, by now, of the requests made since a day. */
    public Map<Outcome, Integer> outcomes(Long ownerId, Long warehouseId, LocalDate since) {
        Map<Outcome, Integer> out = new EnumMap<>(Outcome.class);
        jdbc.query("""
                SELECT CASE WHEN b.confirmed_at IS NOT NULL OR b.status IN ('CONFIRMED', 'COMPLETED', 'REFUND_PENDING', 'REFUNDED')
                                 THEN 'BOOKED'
                            WHEN b.status = 'REQUESTED' THEN 'WAITING_FOR_OWNER'
                            WHEN b.status IN ('OWNER_APPROVED', 'PAYMENT_PENDING') THEN 'WAITING_FOR_PAYMENT'
                            WHEN b.status = 'REJECTED' THEN 'DECLINED'
                            WHEN b.status = 'EXPIRED' THEN 'UNPAID' ELSE 'CANCELLED' END AS outcome, count(*) AS n
                  FROM bookings b JOIN warehouses w ON w.id = b.warehouse_id
                 WHERE (b.created_at%s)::date >= CAST(:since AS date) AND %s GROUP BY 1""".formatted(LOCAL, MINE),
                of(ownerId, warehouseId).addValue("since", since),
                rs -> { out.put(Outcome.valueOf(rs.getString("outcome")), rs.getInt("n")); });
        return out;
    }

    /** The middle time the owner took to answer, or null when nothing was answered. */
    public Duration usualAnswer(Long ownerId, Long warehouseId, LocalDate since) {
        Double seconds = jdbc.queryForObject("""
                SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM b.owner_decision_at - b.created_at))
                  FROM bookings b JOIN warehouses w ON w.id = b.warehouse_id
                 WHERE b.owner_decision_at IS NOT NULL AND (b.created_at%s)::date >= CAST(:since AS date) AND %s
                """.formatted(LOCAL, MINE), of(ownerId, warehouseId).addValue("since", since), Double.class);
        return seconds == null ? null : Duration.ofSeconds(Math.round(seconds));
    }

    /** Everything ever paid for this owner's space, less what went back. */
    public BigDecimal keptEver(Long ownerId, boolean test) {
        return activity(ownerId, null, LocalDate.of(2000, 1, 1), test).stream()
                .map(a -> a.collected().subtract(a.refunded())).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
