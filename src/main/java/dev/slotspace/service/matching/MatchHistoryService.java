package dev.slotspace.service.matching;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.slotspace.domain.RecommendationRequest;
import dev.slotspace.domain.RecommendationResult;
import dev.slotspace.repository.RecommendationRequestRepository;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.repository.WarehouseZoneRepository;
import dev.slotspace.service.ai.ExtractedRequirement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * What a signed-in customer asked the matchmaker and what it answered, so an
 * answer can be explained later. Visitors who are not signed in leave nothing.
 *
 * <p>The dashboard's recommendations start from the last request but are matched
 * again each time. A stored answer goes stale the moment somebody books a zone.
 */
@Service
public class MatchHistoryService {

    /** Kept for each customer. Older ones are deleted. */
    static final int KEPT = 20;
    private static final Logger log = LoggerFactory.getLogger(MatchHistoryService.class);

    /** @param newDates the dates asked for have begun or passed, so they were left out */
    public record Recommended(String asked, boolean newDates, List<WarehouseMatch> matches) {}

    private final RecommendationRequestRepository requests;
    private final UserRepository users;
    private final WarehouseRepository warehouses;
    private final WarehouseZoneRepository zones;
    private final WarehouseMatcher matcher;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    public MatchHistoryService(RecommendationRequestRepository requests, UserRepository users,
                               WarehouseRepository warehouses, WarehouseZoneRepository zones,
                               WarehouseMatcher matcher, ObjectMapper json, TransactionTemplate tx) {
        this.requests = requests;
        this.users = users;
        this.warehouses = warehouses;
        this.zones = zones;
        this.matcher = matcher;
        this.json = json;
        this.tx = tx;
    }

    /** Never fails the page: the customer came for the answer, not for the record of it. */
    public void record(Long customerId, MatchResult result) {
        try {
            tx.executeWithoutResult(s -> save(customerId, result));
        } catch (RuntimeException e) {
            log.warn("Could not keep a matchmaker request: {}", e.toString());
        }
    }

    private void save(Long customerId, MatchResult result) {
        ExtractedRequirement asked = result.requirement();
        RecommendationRequest r = new RecommendationRequest();
        r.setCustomer(users.getReferenceById(customerId));
        r.setRawRequest(asked.originalText() == null ? "" : asked.originalText());
        r.setExtracted(write(asked));
        r.setClarifications(write(asked.unknowns()));
        r.setExtractionSource(asked.source());
        r.setEligibleCount(result.matches().size());
        int rank = 1;
        for (WarehouseMatch m : result.matches()) {
            RecommendationResult one = new RecommendationResult();
            one.setRequest(r);
            one.setWarehouse(warehouses.getReferenceById(m.warehouseId()));
            one.setZone(zones.getReferenceById(m.zoneId()));
            one.setRank(rank++);
            one.setScore(m.score());
            one.setBreakdown(write(m.components()));
            one.setExplanation(shorten(m.headline()));
            one.setLimitations(shorten(String.join(" ", m.caveats())));
            r.getResults().add(one);
        }
        requests.saveAndFlush(r);
        requests.keepLatest(customerId, KEPT);
    }

    /** The best three for what they last asked, checked against what is free now. */
    @Transactional(readOnly = true, propagation = Propagation.SUPPORTS)
    public Optional<Recommended> recommended(Long customerId) {
        return requests.findFirstByCustomerIdOrderByCreatedAtDescIdDesc(customerId).flatMap(r -> {
            try {
                ExtractedRequirement asked = json.readValue(r.getExtracted(), ExtractedRequirement.class);
                boolean passed = asked.startDate() != null && asked.startDate().isBefore(LocalDate.now());
                List<WarehouseMatch> found = matcher.match(passed ? asked.withoutDates() : asked).matches();
                return found.isEmpty() ? Optional.empty() : Optional.of(new Recommended(r.getRawRequest(), passed,
                        found.stream().limit(3).toList()));
            } catch (JsonProcessingException e) {
                log.warn("Matchmaker request {} cannot be read back", r.getId());
                return Optional.empty();
            }
        });
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String shorten(String s) {
        return s == null || s.length() <= 1024 ? s : s.substring(0, 1023) + "…";
    }
}
