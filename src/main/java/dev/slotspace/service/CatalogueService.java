package dev.slotspace.service;

import dev.slotspace.domain.Facility;
import dev.slotspace.domain.GoodsCategory;
import dev.slotspace.repository.FacilityRepository;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.ValidationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The kinds of goods and the facilities listings are described with. Entries are
 * retired rather than deleted: listings and bookings already use them.
 */
@Service
@PreAuthorize("hasRole('ADMIN')")
public class CatalogueService {

    public static final List<String> GROUPS = List.of("SECURITY", "HANDLING", "UTILITIES", "CLIMATE", "GENERAL");

    public record Goods(Long id, String name, String description, boolean hazardous, boolean temperature, boolean humidity,
                        boolean active, int listings) {}

    public record Amenity(Long id, String name, String group, boolean security, boolean active, int listings) {}

    private final GoodsCategoryRepository goods;
    private final FacilityRepository facilities;
    private final JdbcTemplate jdbc;
    private final AuditService audit;

    public CatalogueService(GoodsCategoryRepository goods, FacilityRepository facilities, JdbcTemplate jdbc, AuditService audit) {
        this.goods = goods;
        this.facilities = facilities;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<Goods> goods() {
        Map<Long, Integer> used = uses("SELECT goods_category_id, count(*) FROM warehouse_goods GROUP BY 1");
        return goods.findAll().stream().sorted(Comparator.comparing((GoodsCategory g) -> !g.isActive())
                        .thenComparing(GoodsCategory::getName, String.CASE_INSENSITIVE_ORDER))
                .map(g -> new Goods(g.getId(), g.getName(), g.getDescription(), g.isHazardous(), g.isRequiresTemperatureControl(),
                        g.isRequiresHumidityControl(), g.isActive(), used.getOrDefault(g.getId(), 0))).toList();
    }

    @Transactional(readOnly = true)
    public List<Amenity> facilities() {
        Map<Long, Integer> used = uses("SELECT facility_id, count(*) FROM warehouse_facilities GROUP BY 1");
        return facilities.findAll().stream().sorted(Comparator.comparing((Facility f) -> !f.isActive())
                        .thenComparing(Facility::getGrouping).thenComparing(Facility::getName, String.CASE_INSENSITIVE_ORDER))
                .map(f -> new Amenity(f.getId(), f.getName(), f.getGrouping(), f.isSecurityRelated(), f.isActive(),
                        used.getOrDefault(f.getId(), 0))).toList();
    }

    /** @param id null to add one */
    @Transactional
    public void saveGoods(Long id, String name, String description, boolean hazardous, boolean temperature, boolean humidity,
                          Long adminId) {
        String called = name(name);
        String about = description == null || description.isBlank() ? null : description.strip();
        if (about != null && about.length() > 300) {
            throw new ValidationException("Keep the description under 300 characters.");
        }
        if (goods.findAll().stream().anyMatch(g -> !g.getId().equals(id) && g.getName().equalsIgnoreCase(called))) {
            throw new ValidationException("There is already a kind of goods called " + called + ".");
        }
        GoodsCategory g = id == null ? new GoodsCategory() : goods.findById(id).orElseThrow(() -> new NotFoundException("Goods", id));
        if (id == null) {
            g.setCode(code(called, goods::existsByCodeIgnoreCase));
        }
        g.setName(called);
        g.setDescription(about);
        g.setHazardous(hazardous);
        g.setRequiresTemperatureControl(temperature);
        g.setRequiresHumidityControl(humidity);
        goods.save(g);
        audit.recordWithin(adminId, id == null ? "CATALOGUE_ADDED" : "CATALOGUE_CHANGED", null, null, Map.of("goods", called,
                "hazardous", hazardous, "temperatureControl", temperature, "humidityControl", humidity));
    }

    @Transactional
    public void saveFacility(Long id, String name, String group, boolean security, Long adminId) {
        String called = name(name);
        if (!GROUPS.contains(group)) {
            throw new ValidationException("Choose one of the groups.");
        }
        if (facilities.findAll().stream().anyMatch(f -> !f.getId().equals(id) && f.getName().equalsIgnoreCase(called))) {
            throw new ValidationException("There is already a facility called " + called + ".");
        }
        Facility f = id == null ? new Facility() : facilities.findById(id).orElseThrow(() -> new NotFoundException("Facility", id));
        if (id == null) {
            f.setCode(code(called, facilities::existsByCodeIgnoreCase));
        }
        f.setName(called);
        f.setGrouping(group);
        f.setSecurityRelated(security);
        facilities.save(f);
        audit.recordWithin(adminId, id == null ? "CATALOGUE_ADDED" : "CATALOGUE_CHANGED", null, null,
                Map.of("facility", called, "group", group));
    }

    @Transactional
    public String switchGoods(Long id, Long adminId) {
        GoodsCategory g = goods.findById(id).orElseThrow(() -> new NotFoundException("Goods", id));
        g.setActive(!g.isActive());
        return switched(g.getName(), g.isActive(), "goods", adminId);
    }

    @Transactional
    public String switchFacility(Long id, Long adminId) {
        Facility f = facilities.findById(id).orElseThrow(() -> new NotFoundException("Facility", id));
        f.setActive(!f.isActive());
        return switched(f.getName(), f.isActive(), "facility", adminId);
    }

    private String switched(String name, boolean active, String what, Long adminId) {
        audit.recordWithin(adminId, active ? "CATALOGUE_RETURNED" : "CATALOGUE_RETIRED", null, null, Map.of(what, name));
        return active ? name + " can be chosen again." : name + " is retired. Listings that have it keep it; nobody can choose it now.";
    }

    private Map<Long, Integer> uses(String sql) {
        Map<Long, Integer> out = new HashMap<>();
        jdbc.query(sql, rs -> { out.put(rs.getLong(1), rs.getInt(2)); });
        return out;
    }

    private static String name(String raw) {
        String s = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        if (s.length() < 2 || s.length() > 80) {
            throw new ValidationException("Give it a name of 2 to 80 characters.");
        }
        return s;
    }

    /** What other parts of the platform know it by. It never changes, even when the name does. */
    private static String code(String name, java.util.function.Predicate<String> taken) {
        String base = name.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("^_|_$", "");
        base = base.isEmpty() ? "ITEM" : base.substring(0, Math.min(56, base.length()));
        String code = base;
        for (int n = 2; taken.test(code); n++) {
            code = base + "_" + n;
        }
        return code;
    }
}
