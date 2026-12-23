package dev.slotspace.web.controller;

import dev.slotspace.domain.enums.Role;
import dev.slotspace.dto.request.MatchmakerForm;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.ai.ExtractedRequirement;
import dev.slotspace.service.ai.ExtractionSource;
import dev.slotspace.service.ai.RequirementExtractionService;
import dev.slotspace.service.ai.Vocabulary;
import dev.slotspace.service.matching.MatchHistoryService;
import dev.slotspace.service.matching.MatchResult;
import dev.slotspace.service.matching.WarehouseMatcher;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.util.List;

/**
 * The AI matchmaker: a sentence in, ranked real warehouses out.
 *
 * <p>Two steps, kept separate on purpose. Reading the sentence is the only
 * place a language model is involved, and all it produces is a set of
 * requirements. Choosing and ranking warehouses is Java against the database,
 * so every recommendation names a listing that exists at a price its owner
 * set.
 */
@Controller
@RequestMapping("/ai-matchmaker")
public class MatchmakerController {

    private final RequirementExtractionService extraction;
    private final WarehouseMatcher matcher;
    private final MatchHistoryService history;

    public MatchmakerController(RequirementExtractionService extraction,
                                WarehouseMatcher matcher, MatchHistoryService history) {
        this.history = history;
        this.extraction = extraction;
        this.matcher = matcher;
    }

    @GetMapping
    public String form(Model model) {
        model.addAttribute("form", new MatchmakerForm());
        addContext(model);
        return "public/matchmaker";
    }

    /** Reads the sentence, then matches. */
    @PostMapping
    public String describe(@Valid @ModelAttribute("form") MatchmakerForm form,
                           BindingResult binding, Model model) {
        addContext(model);
        if (binding.hasErrors() || !form.hasText()) {
            if (!form.hasText()) {
                model.addAttribute("emptyRequest",
                        "Describe what you need in a sentence or two and I will read it.");
            }
            return "public/matchmaker";
        }

        ExtractedRequirement requirement = extraction.extract(form.getQ());
        MatchResult result = matcher.match(requirement);
        keep(result);
        fillPanel(form, result.requirement());
        model.addAttribute("result", result);
        return "public/matchmaker";
    }

    /**
     * Matches on the values the customer corrected, with no reader involved.
     * The result is attributed to them rather than to a model.
     */
    @PostMapping("/refine")
    public String refine(@Valid @ModelAttribute("form") MatchmakerForm form,
                         BindingResult binding, Model model) {
        addContext(model);

        Vocabulary vocabulary = extraction.vocabulary();
        ExtractedRequirement.Builder b = ExtractedRequirement.builder(
                form.getQ() == null ? "" : form.getQ(), ExtractionSource.CUSTOMER_EDITED);

        b.city(vocabulary.matchCity(form.getCity()))
         .areaSqft(form.getAreaSqft())
         .startDate(form.getStartDate())
         .endDate(form.getEndDate())
         .monthlyBudget(form.getMonthlyBudget())
         .minHeightFt(form.getMinHeightFt())
         .palletCount(form.getPalletCount())
         .temperatureControlled(form.getTemperatureControlled())
         .humidityControlled(form.getHumidityControlled())
         .hazardous(form.getHazardous())
         .needsForklift(form.getNeedsForklift());

        // Only codes the catalogue holds, exactly as for a model's answer.
        form.getGoodsCodes().stream().filter(vocabulary::hasGoods).forEach(b::goods);
        form.getFacilityCodes().stream().filter(vocabulary::hasFacility).forEach(b::facility);

        if (form.getStartDate() != null && form.getEndDate() != null
                && form.getEndDate().isBefore(form.getStartDate())) {
            binding.rejectValue("endDate", "order", "The last day cannot be before the first");
        }
        if (binding.hasErrors()) {
            // The panel is part of the result, so it is still rendered: the
            // customer keeps what they typed and sees what is wrong with it.
            model.addAttribute("result", new MatchResult(b.build(), List.of(), 0, List.of(),
                    List.of("Nothing was searched. Correct the highlighted field and try again.")));
            return "public/matchmaker";
        }

        MatchResult result = matcher.match(b.build());
        keep(result);
        fillPanel(form, result.requirement());
        model.addAttribute("result", result);
        return "public/matchmaker";
    }

    /** Only a customer's own requests are kept: they are what the dashboard recommends from. */
    private void keep(MatchResult result) {
        CurrentUser.get().filter(u -> u.getRole() == Role.CUSTOMER).ifPresent(u -> history.record(u.getId(), result));
    }

    /** Copies what was read into the panel, so the customer can correct it. */
    private void fillPanel(MatchmakerForm form, ExtractedRequirement r) {
        form.setCity(r.city());
        form.setAreaSqft(r.areaSqft());
        form.setStartDate(r.startDate());
        form.setEndDate(r.endDate());
        form.setMonthlyBudget(r.monthlyBudget());
        form.setMinHeightFt(r.minHeightFt());
        form.setPalletCount(r.palletCount());
        form.setTemperatureControlled(r.temperatureControlled());
        form.setHumidityControlled(r.humidityControlled());
        form.setHazardous(r.hazardous());
        form.setNeedsForklift(r.needsForklift());
        form.setGoodsCodes(List.copyOf(r.goodsCodes()));
        form.setFacilityCodes(List.copyOf(r.facilityCodes()));
    }

    private void addContext(Model model) {
        Vocabulary vocabulary = extraction.vocabulary();
        model.addAttribute("vocabulary", vocabulary);
        model.addAttribute("modelConfigured", extraction.isModelConfigured());
        model.addAttribute("active", "ai");
        model.addAttribute("hardCodes", List.of(ExtractedRequirement.TEMPERATURE_CONTROL,
                ExtractedRequirement.HUMIDITY_CONTROL, ExtractedRequirement.HAZMAT_CERTIFIED));
        model.addAttribute("examples", List.of(
                "I need about 2,000 sq ft in Ludhiana for packaged garments, "
                + "for 6 months, with CCTV and a loading dock. Budget around ₹35,000 a month.",
                "Cold storage near Pune for frozen goods, 1,200 sq ft, 3 months from March.",
                "Looking for 800 sq ft in Coimbatore to keep machinery and spare parts, "
                + "needs forklift access and 25 ft height."));
    }
}
