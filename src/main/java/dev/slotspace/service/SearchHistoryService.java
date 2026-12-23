package dev.slotspace.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.slotspace.domain.SearchHistory;
import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.SearchSource;
import dev.slotspace.dto.request.WarehouseSearchFilter;
import dev.slotspace.repository.SearchHistoryRepository;
import dev.slotspace.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Keeps what a signed-in customer searched for, so recommendations can be
 * explained later and so the matchmaker can reuse earlier criteria. Written in
 * its own transaction: a failure here must never fail the search itself.
 */
@Service
public class SearchHistoryService {

    private static final Logger log = LoggerFactory.getLogger(SearchHistoryService.class);

    private final SearchHistoryRepository history;
    private final UserRepository users;
    private final ObjectMapper json;

    public SearchHistoryService(SearchHistoryRepository history, UserRepository users,
                                ObjectMapper json) {
        this.history = history;
        this.users = users;
        this.json = json;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFilterSearch(Long userId, WarehouseSearchFilter filter, long resultCount) {
        try {
            User user = users.getReferenceById(userId);
            SearchHistory row = new SearchHistory();
            row.setCustomer(user);
            row.setSource(SearchSource.MANUAL);
            row.setRawQuery(filter.getQ());
            row.setCriteria(json.writeValueAsString(describe(filter)));
            row.setResultCount((int) Math.min(resultCount, Integer.MAX_VALUE));
            history.save(row);
        } catch (JsonProcessingException e) {
            log.warn("Could not serialise search criteria: {}", e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Could not record search history: {}", e.toString());
        }
    }

    @Transactional(readOnly = true)
    public List<SearchHistory> recent(Long userId) {
        return history.findTop5ByCustomerIdOrderByCreatedAtDesc(userId);
    }

    /** Only the filters that were set, so the stored record stays readable. */
    private Map<String, Object> describe(WarehouseSearchFilter f) {
        Map<String, Object> m = new LinkedHashMap<>();
        put(m, "q", f.getQ());
        put(m, "city", f.getCity());
        put(m, "state", f.getState());
        put(m, "pincode", f.getPincode());
        put(m, "type", f.getType());
        put(m, "verifiedOnly", f.getVerifiedOnly());
        put(m, "minRating", f.getMinRating());
        put(m, "minArea", f.getMinArea());
        put(m, "maxArea", f.getMaxArea());
        put(m, "minHeightFt", f.getMinHeightFt());
        put(m, "minPallets", f.getMinPallets());
        put(m, "accessPath", f.getAccessPath());
        put(m, "floorLevel", f.getFloorLevel());
        put(m, "temperatureControlled", f.getTemperatureControlled());
        put(m, "humidityControlled", f.getHumidityControlled());
        put(m, "hazmatCertified", f.getHazmatCertified());
        put(m, "minPricePerSqft", f.getMinPricePerSqft());
        put(m, "maxPricePerSqft", f.getMaxPricePerSqft());
        put(m, "monthlyBudget", f.getMonthlyBudget());
        put(m, "availableFrom", f.getAvailableFrom());
        put(m, "availableTo", f.getAvailableTo());
        put(m, "durationDays", f.getDurationDays());
        put(m, "sort", f.getSort());
        if (!f.getFacilityIds().isEmpty()) m.put("facilityIds", f.getFacilityIds());
        if (!f.getGoodsCategoryIds().isEmpty()) m.put("goodsCategoryIds", f.getGoodsCategoryIds());
        if (f.hasGeo()) {
            m.put("near", Map.of("lat", f.getNearLat(), "lng", f.getNearLng(),
                    "radiusKm", f.radiusKmOrDefault()));
        }
        return m;
    }

    private void put(Map<String, Object> m, String key, Object value) {
        if (value == null) return;
        if (value instanceof String s && s.isBlank()) return;
        if (value instanceof Boolean b && !b) return;
        m.put(key, value instanceof Enum<?> e ? e.name() : value);
    }
}
