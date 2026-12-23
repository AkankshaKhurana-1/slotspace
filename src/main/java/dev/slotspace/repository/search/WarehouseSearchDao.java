package dev.slotspace.repository.search;

import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.dto.request.WarehouseSearchFilter;
import dev.slotspace.dto.response.WarehouseSearchRow;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Explore search. Written as SQL rather than a Specification because the
 * question is "which warehouses have at least one zone that qualifies", which
 * needs aggregation over zones, an availability check per zone, a facility
 * check that requires all of a set, and an optional distance.
 *
 * <p>Zone-level conditions are applied inside the matching_zones term, so the
 * counts and the "from" price describe the zones that actually matched, not
 * the warehouse's full inventory.
 */
@Repository
public class WarehouseSearchDao {

    /** Earth's mean radius in kilometres, for the haversine term. */
    private static final double EARTH_KM = 6371.0088;

    private final NamedParameterJdbcTemplate jdbc;

    public WarehouseSearchDao(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Page(List<WarehouseSearchRow> rows, long total) {}

    public Page search(WarehouseSearchFilter f, int pageSize) {
        MapSqlParameterSource p = new MapSqlParameterSource();
        String zoneWhere = zonePredicates(f, p);
        String warehouseWhere = warehousePredicates(f, p);
        String distanceExpr = distanceExpression(f, p);

        String base = """
                WITH matching_zones AS (
                    SELECT z.id, z.warehouse_id, z.usable_area_sqft, z.price_per_sqft_month, z.height_ft
                    FROM warehouse_zones z
                    WHERE z.status = 'ACTIVE'
                """ + zoneWhere + """
                )
                SELECT w.id, w.slug, w.name, w.city, w.state, w.locality, w.warehouse_type,
                       w.status, w.location_precision, w.latitude, w.longitude,
                       w.rating_average, w.rating_count,
                       (SELECT regexp_replace(m.public_url, '\\.jpg$', '-s.jpg') FROM warehouse_media m
                         WHERE m.warehouse_id = w.id AND m.approved
                         ORDER BY m.primary_image DESC, m.sort_order, m.id LIMIT 1) AS image_url,
                       COUNT(mz.id)                      AS matching_zones,
                       MIN(mz.usable_area_sqft)          AS smallest_sqft,
                       MAX(mz.usable_area_sqft)          AS largest_sqft,
                       MIN(mz.price_per_sqft_month)      AS lowest_price,
                       MAX(mz.height_ft)                 AS max_height,
                       """ + distanceExpr + """
                 AS distance_km
                FROM warehouses w
                JOIN matching_zones mz ON mz.warehouse_id = w.id
                WHERE w.status = 'VERIFIED'
                """ + warehouseWhere + """
                GROUP BY w.id
                """;

        String having = havingClause(f, p);

        Long total = jdbc.queryForObject(
                "SELECT count(*) FROM (" + base + having + ") t", p, Long.class);

        p.addValue("limit", pageSize);
        p.addValue("offset", (long) Math.max(0, f.getPage()) * pageSize);

        List<WarehouseSearchRow> rows = jdbc.query(
                base + having + orderBy(f) + " LIMIT :limit OFFSET :offset", p,
                (rs, i) -> new WarehouseSearchRow(
                        rs.getLong("id"),
                        rs.getString("slug"),
                        rs.getString("name"),
                        rs.getString("city"),
                        rs.getString("state"),
                        rs.getString("locality"),
                        rs.getString("warehouse_type"),
                        "VERIFIED".equals(rs.getString("status")),
                        rs.getString("location_precision"),
                        rs.getBigDecimal("latitude"),
                        rs.getBigDecimal("longitude"),
                        rs.getBigDecimal("rating_average"),
                        rs.getInt("rating_count"),
                        rs.getString("image_url"),
                        rs.getInt("matching_zones"),
                        rs.getBigDecimal("smallest_sqft"),
                        rs.getBigDecimal("largest_sqft"),
                        rs.getBigDecimal("lowest_price"),
                        rs.getBigDecimal("max_height"),
                        rs.getObject("distance_km") == null ? null : rs.getDouble("distance_km")));

        return new Page(rows, total == null ? 0 : total);
    }

    /** City counts for the facet list, under the same filter minus the city. */
    public Map<String, Integer> cityFacets() {
        Map<String, Integer> out = new LinkedHashMap<>();
        jdbc.query("""
                SELECT w.city, count(DISTINCT w.id) AS n
                FROM warehouses w
                JOIN warehouse_zones z ON z.warehouse_id = w.id AND z.status = 'ACTIVE'
                WHERE w.status = 'VERIFIED'
                GROUP BY w.city ORDER BY n DESC, w.city
                """, new MapSqlParameterSource(),
                rs -> { out.put(rs.getString("city"), rs.getInt("n")); });
        return out;
    }

    // ------------------------------------------------------------------
    // predicate building
    // ------------------------------------------------------------------

    private String zonePredicates(WarehouseSearchFilter f, MapSqlParameterSource p) {
        List<String> c = new ArrayList<>();

        if (f.getMinArea() != null) {
            c.add("z.usable_area_sqft >= :minArea");
            p.addValue("minArea", f.getMinArea());
        }
        if (f.getMaxArea() != null) {
            c.add("z.usable_area_sqft <= :maxArea");
            p.addValue("maxArea", f.getMaxArea());
        }
        // Climate is a property of the zone, so the zone that is big enough
        // must be the same one that is cooled.
        if (Boolean.TRUE.equals(f.getTemperatureControlled())) {
            c.add("z.temperature_controlled");
        }
        if (Boolean.TRUE.equals(f.getHumidityControlled())) {
            c.add("z.humidity_controlled");
        }
        if (f.getMinHeightFt() != null) {
            c.add("z.height_ft >= :minHeight");
            p.addValue("minHeight", f.getMinHeightFt());
        }
        if (f.getMinPallets() != null) {
            c.add("COALESCE(z.pallet_capacity, 0) >= :minPallets");
            p.addValue("minPallets", f.getMinPallets());
        }
        if (f.getAccessPath() != null) {
            c.add("z.access_path = :accessPath");
            p.addValue("accessPath", f.getAccessPath().name());
        }
        if (f.getFloorLevel() != null) {
            c.add("z.floor_level = :floorLevel");
            p.addValue("floorLevel", f.getFloorLevel());
        }
        if (f.getMinPricePerSqft() != null) {
            c.add("z.price_per_sqft_month >= :minPrice");
            p.addValue("minPrice", f.getMinPricePerSqft());
        }
        if (f.getMaxPricePerSqft() != null) {
            c.add("z.price_per_sqft_month <= :maxPrice");
            p.addValue("maxPrice", f.getMaxPricePerSqft());
        }

        // A budget is only meaningful against an area, so it bounds the whole
        // zone's monthly cost when one is given and the rate otherwise.
        if (f.getMonthlyBudget() != null) {
            if (f.getMinArea() != null) {
                c.add("z.price_per_sqft_month * :budgetArea <= :monthlyBudget");
                p.addValue("budgetArea", f.getMinArea());
            } else {
                c.add("z.price_per_sqft_month * z.usable_area_sqft <= :monthlyBudget");
            }
            p.addValue("monthlyBudget", f.getMonthlyBudget());
        }

        Integer stay = f.effectiveDurationDays();
        if (stay != null) {
            c.add("z.min_booking_days <= :stay");
            p.addValue("stay", stay);
        }

        // Goods: the zone's own list when it has one, otherwise the warehouse's.
        if (!f.getGoodsCategoryIds().isEmpty()) {
            c.add("""
                  (
                    CASE WHEN EXISTS (SELECT 1 FROM zone_goods zg WHERE zg.zone_id = z.id)
                         THEN EXISTS (SELECT 1 FROM zone_goods zg
                                       WHERE zg.zone_id = z.id AND zg.goods_category_id IN (:goodsIds))
                         ELSE EXISTS (SELECT 1 FROM warehouse_goods wg
                                       WHERE wg.warehouse_id = z.warehouse_id
                                         AND wg.goods_category_id IN (:goodsIds))
                    END
                  )""");
            p.addValue("goodsIds", f.getGoodsCategoryIds());
        }

        // Availability: no owner blackout and no booking that holds the zone.
        if (f.hasDateWindow()) {
            c.add("""
                  NOT EXISTS (SELECT 1 FROM zone_blackouts zb
                               WHERE zb.zone_id = z.id
                                 AND daterange(zb.start_date, zb.end_date, '[]')
                                  && daterange(:fromDate, :toDate, '[]'))""");
            c.add("""
                  NOT EXISTS (SELECT 1 FROM bookings b
                               WHERE b.zone_id = z.id
                                 AND b.status IN (:holdingStatuses)
                                 AND daterange(b.start_date, b.end_date, '[]')
                                  && daterange(:fromDate, :toDate, '[]'))""");
            p.addValue("fromDate", f.getAvailableFrom());
            p.addValue("toDate", f.getAvailableTo());
            p.addValue("holdingStatuses", BookingStatus.HOLDING_STATUSES.stream()
                    .map(Enum::name).toList());
        }

        return c.isEmpty() ? "" : "  AND " + String.join("\n  AND ", c) + "\n";
    }

    private String warehousePredicates(WarehouseSearchFilter f, MapSqlParameterSource p) {
        List<String> c = new ArrayList<>();

        if (notBlank(f.getQ())) {
            c.add("""
                  (lower(w.name) LIKE :q OR lower(w.city) LIKE :q
                   OR lower(COALESCE(w.locality,'')) LIKE :q
                   OR lower(COALESCE(w.state,'')) LIKE :q)""");
            p.addValue("q", "%" + f.getQ().trim().toLowerCase(Locale.ROOT) + "%");
        }
        if (notBlank(f.getCity())) {
            c.add("lower(w.city) = :city");
            p.addValue("city", f.getCity().trim().toLowerCase(Locale.ROOT));
        }
        if (notBlank(f.getState())) {
            c.add("lower(COALESCE(w.state,'')) = :state");
            p.addValue("state", f.getState().trim().toLowerCase(Locale.ROOT));
        }
        if (notBlank(f.getPincode())) {
            c.add("w.pincode = :pincode");
            p.addValue("pincode", f.getPincode().trim());
        }
        if (f.getType() != null) {
            c.add("w.warehouse_type = :type");
            p.addValue("type", f.getType().name());
        }
        if (f.getMinRating() != null) {
            c.add("w.rating_average >= :minRating AND w.rating_count > 0");
            p.addValue("minRating", f.getMinRating());
        }

        // Every requested facility must be present, not merely one of them.
        List<Long> wanted = new ArrayList<>(f.getFacilityIds());
        addFacilityCode(f.getHazmatCertified(), "HAZMAT_CERTIFIED", c, p, "fHaz");
        if (!wanted.isEmpty()) {
            c.add("""
                  (SELECT count(*) FROM warehouse_facilities wf
                    WHERE wf.warehouse_id = w.id AND wf.facility_id IN (:facilityIds))
                   = :facilityCount""");
            p.addValue("facilityIds", wanted);
            p.addValue("facilityCount", (long) wanted.size());
        }

        if (f.hasGeo()) {
            c.add("w.latitude IS NOT NULL AND w.longitude IS NOT NULL");
        }

        return c.isEmpty() ? "" : "  AND " + String.join("\n  AND ", c) + "\n";
    }

    private void addFacilityCode(Boolean wanted, String code, List<String> c,
                                 MapSqlParameterSource p, String key) {
        if (!Boolean.TRUE.equals(wanted)) return;
        c.add("EXISTS (SELECT 1 FROM warehouse_facilities wf JOIN facilities fa ON fa.id = wf.facility_id"
                + " WHERE wf.warehouse_id = w.id AND fa.code = :" + key + ")");
        p.addValue(key, code);
    }

    /** Haversine in SQL, or a null literal when no point was given. */
    private String distanceExpression(WarehouseSearchFilter f, MapSqlParameterSource p) {
        if (!f.hasGeo()) {
            return "CAST(NULL AS double precision)";
        }
        p.addValue("lat", f.getNearLat());
        p.addValue("lng", f.getNearLng());
        return "MIN(" + EARTH_KM + " * 2 * asin(sqrt("
                + "power(sin(radians(w.latitude - CAST(:lat AS numeric)) / 2), 2)"
                + " + cos(radians(CAST(:lat AS numeric))) * cos(radians(w.latitude))"
                + " * power(sin(radians(w.longitude - CAST(:lng AS numeric)) / 2), 2))))";
    }

    /** The radius is a filter on the aggregated distance, so it belongs here. */
    private String havingClause(WarehouseSearchFilter f, MapSqlParameterSource p) {
        if (!f.hasGeo()) return "";
        p.addValue("radiusKm", (double) f.radiusKmOrDefault());
        return "HAVING " + distanceExpression(f, p) + " <= :radiusKm\n";
    }

    private String orderBy(WarehouseSearchFilter f) {
        String sort = f.getSort() == null ? "relevance" : f.getSort();
        return switch (sort) {
            case "price_asc"  -> " ORDER BY MIN(mz.price_per_sqft_month) ASC, w.id";
            case "price_desc" -> " ORDER BY MIN(mz.price_per_sqft_month) DESC, w.id";
            case "area_desc"  -> " ORDER BY MAX(mz.usable_area_sqft) DESC, w.id";
            case "rating"     -> " ORDER BY w.rating_count > 0 DESC, w.rating_average DESC, w.id";
            case "newest"     -> " ORDER BY w.created_at DESC, w.id";
            case "distance"   -> f.hasGeo() ? " ORDER BY distance_km ASC, w.id" : " ORDER BY w.id";
            // Relevance: nearest first when a point is given, otherwise the
            // listings offering the most qualifying choice, then best rated.
            default -> f.hasGeo()
                    ? " ORDER BY distance_km ASC, w.rating_average DESC, w.id"
                    : " ORDER BY COUNT(mz.id) DESC, w.rating_average DESC, w.id";
        };
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
