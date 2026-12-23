package dev.slotspace.ai;

import dev.slotspace.service.ai.ExtractedRequirement;
import dev.slotspace.service.ai.ExtractionSource;
import dev.slotspace.service.ai.RuleBasedRequirementExtractor;
import dev.slotspace.service.ai.Vocabulary;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fallback reader. It is what runs when no language model is configured,
 * so it has to be genuinely useful — and, just as importantly, it has to
 * refuse to invent what the customer did not say.
 */
class RuleBasedRequirementExtractorTest {

    private final RuleBasedRequirementExtractor extractor = new RuleBasedRequirementExtractor();

    private static final Vocabulary VOCAB = new Vocabulary(
            List.of(new Vocabulary.Term("PACKAGED_GARMENTS", "Packaged garments"),
                    new Vocabulary.Term("FROZEN_GOODS", "Frozen goods"),
                    new Vocabulary.Term("MACHINERY", "Machinery and equipment")),
            List.of(new Vocabulary.Term("CCTV", "CCTV surveillance"),
                    new Vocabulary.Term("LOADING_DOCK", "Loading dock"),
                    new Vocabulary.Term("WEIGHBRIDGE", "Weighbridge"),
                    new Vocabulary.Term("POWER_BACKUP", "Power backup")),
            List.of("Ludhiana", "Pune", "Coimbatore"));

    private ExtractedRequirement read(String text) {
        return extractor.extract(text, VOCAB);
    }

    @Test
    @DisplayName("a full sentence yields city, area, goods, facilities, budget and dates")
    void readsEverythingItCan() {
        ExtractedRequirement r = read("I need about 2,000 sq ft in Ludhiana for packaged "
                + "garments, for 6 months, with CCTV and a loading dock. "
                + "Budget around Rs 35000 a month.");

        assertThat(r.city()).isEqualTo("Ludhiana");
        assertThat(r.areaSqft()).isEqualByComparingTo("2000");
        assertThat(r.monthlyBudget()).isEqualByComparingTo("35000");
        assertThat(r.goodsCodes()).containsExactly("PACKAGED_GARMENTS");
        assertThat(r.facilityCodes()).contains("CCTV", "LOADING_DOCK");
        assertThat(r.hasDates()).isTrue();
        assertThat(r.days()).isEqualTo(180);
    }

    @Test
    @DisplayName("it is always labelled as local rules, never as AI")
    void labelsItself() {
        assertThat(read("500 sq ft in Pune").source()).isEqualTo(ExtractionSource.RULE_BASED);
        assertThat(ExtractionSource.RULE_BASED.isLive()).isFalse();
        assertThat(ExtractionSource.RULE_BASED.explanation()).contains("not by AI");
    }

    @Test
    @DisplayName("what the customer did not say stays null and is listed as missing")
    void inventsNothing() {
        ExtractedRequirement r = read("Somewhere to keep machinery.");

        assertThat(r.city()).isNull();
        assertThat(r.areaSqft()).isNull();
        assertThat(r.monthlyBudget()).isNull();
        assertThat(r.startDate()).isNull();
        assertThat(r.unknowns())
                .anyMatch(u -> u.toLowerCase().contains("city"))
                .anyMatch(u -> u.toLowerCase().contains("square feet"))
                .anyMatch(u -> u.toLowerCase().contains("when you need"));
    }

    @Test
    @DisplayName("only codes the catalogue holds come back")
    void staysInsideTheVocabulary() {
        // "chemicals" is a real word but this vocabulary has no such category
        ExtractedRequirement r = read("800 sq ft in Pune for chemicals and solvents.");

        assertThat(r.goodsCodes()).isEmpty();
        assertThat(r.unknowns()).anyMatch(u -> u.toLowerCase().contains("what you plan to store"));
    }

    @Test
    @DisplayName("lakh and k are understood as money")
    void readsIndianMoney() {
        assertThat(read("2 lakh rupees a month, 900 sq ft in Pune").monthlyBudget())
                .isEqualByComparingTo("200000");
        assertThat(read("Rs 45k a month for 600 sqft in Pune").monthlyBudget())
                .isEqualByComparingTo("45000");
    }

    @Test
    @DisplayName("a duration with no start date is assumed, and the assumption is recorded")
    void declaresTheDateAssumption() {
        ExtractedRequirement r = read("1000 sq ft in Pune for 3 months");

        assertThat(r.hasDates()).isTrue();
        assertThat(r.days()).isEqualTo(90);
        assertThat(r.assumptions()).anyMatch(a -> a.contains("No start date was given"));
        assertThat(r.startDate().getDayOfWeek()).isEqualTo(java.time.DayOfWeek.MONDAY);
    }

    @Test
    @DisplayName("height, pallets and the climate flags are read")
    void readsPhysicalNeeds() {
        ExtractedRequirement r = read("Cold storage in Pune for frozen goods, 1500 sqft, "
                + "26 ft clear height, about 120 pallets, 2 months");

        assertThat(r.minHeightFt()).isEqualByComparingTo("26");
        assertThat(r.palletCount()).isEqualTo(120);
        assertThat(r.temperatureControlled()).isTrue();
        assertThat(r.needsForklift()).isTrue();
        assertThat(r.goodsCodes()).contains("FROZEN_GOODS");
    }

    @Test
    @DisplayName("a city name inside a longer word is not a city")
    void doesNotMatchPartialWords() {
        assertThat(read("500 sq ft, punemploy something").city()).isNull();
    }

    @Test
    @DisplayName("an empty request is handled without throwing")
    void toleratesNothing() {
        ExtractedRequirement r = read("");

        assertThat(r.isUsable()).isFalse();
        assertThat(r.originalText()).isEmpty();
        assertThat(r.unknowns()).isNotEmpty();
    }

    @Test
    @DisplayName("a named month in the past is read as next year, not as a date gone by")
    void rollsAMonthForward() {
        ExtractedRequirement r = read("1000 sq ft in Pune from January for 2 months");

        assertThat(r.startDate()).isNotNull();
        assertThat(r.startDate()).isAfterOrEqualTo(LocalDate.now().withDayOfMonth(1));
        assertThat(r.startDate().getMonth()).isEqualTo(java.time.Month.JANUARY);
    }

    @Test
    @DisplayName("area is read with or without a comma, and in several spellings")
    void readsAreaSpellings() {
        for (String s : List.of("1,250 sq ft", "1250 sqft", "1250 square feet", "1250 sf")) {
            assertThat(read(s + " in Pune").areaSqft())
                    .as(s)
                    .isEqualByComparingTo(new BigDecimal("1250"));
        }
    }

    @Test
    @DisplayName("words that merely look like a request are not read as one")
    void readsWordsNotFragments() {
        ExtractedRequirement r = read("I may need 800 sq ft in Pune for groups of garments");

        assertThat(r.startDate()).as("'may' the verb is not May").isNull();
        assertThat(r.facilityCodes()).as("'groups' does not contain a UPS").isEmpty();
        assertThat(read("800 sq ft in Pune in May 2031").startDate())
                .isEqualTo(LocalDate.of(2031, 5, 1));
    }

    @Test
    @DisplayName("what the customer rules out is not read as wanted")
    void respectsNegation() {
        assertThat(read("800 sq ft in Pune, non-hazardous goods").hazardous()).isNull();
        assertThat(read("800 sq ft in Pune, no hazardous goods, without CCTV").hazardous()).isNull();
        assertThat(read("800 sq ft in Pune without CCTV").facilityCodes()).isEmpty();
        assertThat(read("800 sq ft in Pune, hazardous goods").hazardous()).isTrue();
    }

    @Test
    @DisplayName("periods in words, and budgets without a currency sign, are understood")
    void readsEverydayPhrasing() {
        assertThat(read("800 sq ft in Pune for six months").days()).isEqualTo(180);
        assertThat(read("800 sq ft in Pune under 20,000 a month").monthlyBudget())
                .isEqualByComparingTo("20000");
        assertThat(read("800 sq ft in Pune at Rs 16 per sq ft").monthlyBudget())
                .as("a rate is not a monthly total").isNull();
    }
}
