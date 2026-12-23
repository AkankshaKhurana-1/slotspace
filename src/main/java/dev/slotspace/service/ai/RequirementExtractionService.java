package dev.slotspace.service.ai;

import dev.slotspace.repository.FacilityRepository;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.repository.WarehouseRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Turns a typed sentence into requirements, using a language model when one is
 * configured and local keyword rules when one is not.
 *
 * <p>The choice is never hidden. Whatever answers, the result carries the
 * {@link ExtractionSource} that produced it, and the pages show it. A reading
 * by local rules is presented as a reading by local rules, including when it
 * happens because a configured model failed mid-request.
 */
@Service
public class RequirementExtractionService {

    private static final Logger log = LoggerFactory.getLogger(RequirementExtractionService.class);

    private final LlmRequirementExtractor llm;
    private final RuleBasedRequirementExtractor rules;
    private final GoodsCategoryRepository goods;
    private final FacilityRepository facilities;
    private final WarehouseRepository warehouses;

    public RequirementExtractionService(LlmRequirementExtractor llm,
                                        RuleBasedRequirementExtractor rules,
                                        GoodsCategoryRepository goods,
                                        FacilityRepository facilities,
                                        WarehouseRepository warehouses) {
        this.llm = llm;
        this.rules = rules;
        this.goods = goods;
        this.facilities = facilities;
        this.warehouses = warehouses;
    }

    /** Not transactional: a model call must not hold a database connection open. */
    public ExtractedRequirement extract(String text) {
        Vocabulary vocabulary = vocabulary();

        if (llm.isAvailable()) {
            try {
                return llm.extract(text, vocabulary);
            } catch (RuntimeException e) {
                // The customer is told this happened; they are not quietly
                // handed a keyword reading labelled as AI.
                log.warn("The language model could not read the request, "
                        + "falling back to local rules: {}", e.toString());
                return rules.extract(text, vocabulary)
                        .withSource(ExtractionSource.RULE_BASED_AFTER_FAILURE);
            }
        }
        return rules.extract(text, vocabulary);
    }

    /** By local rules whatever is configured, for a caller that already knows the model is down. */
    public ExtractedRequirement extractLocally(String text) {
        return rules.extract(text, vocabulary());
    }

    /** True when a language model is configured and will be used. */
    public boolean isModelConfigured() {
        return llm.isAvailable();
    }

    /**
     * The codes that exist right now. Built per request rather than cached, so
     * a category an administrator retires stops being offered immediately.
     */
    @Transactional(readOnly = true)
    public Vocabulary vocabulary() {
        List<Vocabulary.Term> g = goods.findByActiveTrueOrderByNameAsc().stream()
                .map(c -> new Vocabulary.Term(c.getCode(), c.getName()))
                .toList();
        List<Vocabulary.Term> f = facilities.findByActiveTrueOrderByGroupingAscNameAsc().stream()
                .map(c -> new Vocabulary.Term(c.getCode(), c.getName()))
                .toList();
        return new Vocabulary(g, f, warehouses.findListedCities());
    }
}
