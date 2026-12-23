package dev.slotspace.assistant;

import dev.slotspace.service.ai.RuleBasedRequirementExtractor;
import dev.slotspace.service.ai.Vocabulary;
import dev.slotspace.service.assistant.HelpLibrary;
import dev.slotspace.service.assistant.KeywordPlanner;
import dev.slotspace.service.assistant.Plan;
import dev.slotspace.service.assistant.Plan.Asked;
import dev.slotspace.service.assistant.Plan.Listed;
import dev.slotspace.service.assistant.Topic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.stream.Stream;

import static dev.slotspace.assistant.HelpFixture.ALL;
import static dev.slotspace.assistant.HelpFixture.CHAKAN;
import static dev.slotspace.assistant.HelpFixture.FOCAL;
import static org.assertj.core.api.Assertions.assertThat;

class KeywordPlannerTest {

    private final HelpLibrary help = HelpFixture.library();
    private final KeywordPlanner planner = new KeywordPlanner(help);
    private final RuleBasedRequirementExtractor reader = new RuleBasedRequirementExtractor();
    private final Vocabulary vocabulary = new Vocabulary(terms("PACKAGED_FOOD", "PACKAGED_GARMENTS", "FROZEN_GOODS",
            "PHARMACEUTICALS", "MACHINERY"), terms("CCTV", "LOADING_DOCK", "FORKLIFT", "TEMPERATURE_CONTROL"),
            List.of("Coimbatore", "Ludhiana", "Pune"));

    private static List<Vocabulary.Term> terms(String... codes) {
        return Stream.of(codes).map(c -> new Vocabulary.Term(c, c)).toList();
    }

    private Plan.Step ask(String q, List<Listed> focus, boolean searched) {
        return planner.plan(new Asked(q, ALL, focus, List.of(), searched), reader.extract(q, vocabulary)).steps().get(0);
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', textBlock = """
            Which warehouse is best for my requirements?              | RECOMMEND
            I need 500 sq ft in Ludhiana for garments for 3 months    | RECOMMEND
            Where can I store packaged food?                          | GOODS
            Can I store frozen goods in Pune?                         | GOODS
            Which warehouses have CCTV?                               | FACILITIES
            Tell me about Chakan                                      | FACILITIES
            Is Focal Point free in March?                             | AVAILABILITY
            How much does Chakan cost?                                | PRICE
            What are the prices in Pune?                              | PRICE
            What is the difference between Chakan and Focal Point?    | COMPARE
            What's the status of my booking?                          | MY_BOOKINGS
            hello                                                     | GREETING
            Who won the cricket yesterday?                            | UNKNOWN
            What is the capital of France?                            | UNKNOWN
            """)
    void topics(String question, Topic expected) {
        assertThat(ask(question, List.of(), false).topic()).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', textBlock = """
            How does fractional storage work?                 | fractional-storage
            What is the cancellation policy?                  | cancellation
            Can I cancel my booking?                          | cancellation
            How do I get my money back?                       | cancellation
            How do I book a warehouse?                        | how-to-book
            How is the price worked out?                      | price-formula
            Are my goods insured?                             | insurance
            Is my money held in escrow?                       | escrow
            What is the owner's phone number?                 | contact-owner
            What does SlotSpace charge?                       | platform-fees
            Can I extend my stay?                             | change-dates
            """)
    void policies(String question, String article) {
        Plan.Step step = ask(question, List.of(CHAKAN), false);
        assertThat(step.topic()).isEqualTo(Topic.HELP);
        assertThat(step.articles()).containsExactly(article);
    }

    @Test
    @DisplayName("Every question on the FAQ page finds its own article")
    void faqQuestionsFindThemselves() {
        help.all().forEach(a -> assertThat(ask(a.question(), List.of(), false).articles())
                .as(a.question()).containsExactly(a.id()));
    }

    @Test
    void refersBackToWhatWasBeingDiscussed() {
        assertThat(ask("Which zones are free there?", List.of(CHAKAN), false).warehouses()).containsExactly(CHAKAN);
        assertThat(ask("Can I store packaged food here?", List.of(CHAKAN), false).warehouses()).containsExactly(CHAKAN);
        assertThat(ask("Compare these", List.of(CHAKAN, FOCAL), true).warehouses()).containsExactly(CHAKAN, FOCAL);
    }

    @Test
    void aNameBeatsWhatWasBeingDiscussed() {
        assertThat(ask("What does focal cost?", List.of(CHAKAN), false).warehouses()).containsExactly(FOCAL);
        assertThat(ask("Is the Pune one free?", List.of(FOCAL), false).warehouses()).containsExactly(CHAKAN);
    }

    @Test
    void askingAboutAnyWarehouseIsNotAboutTheLastOne() {
        assertThat(ask("Which warehouses have CCTV?", List.of(CHAKAN), false).warehouses()).isEmpty();
    }

    @Test
    void ordinaryWordsDoNotNameAWarehouse() {
        assertThat(ask("What facilities does an industrial store have?", List.of(), false).warehouses()).isEmpty();
    }

    @Test
    void aShortFollowUpChangesTheSearchOnlyIfThereWasOne() {
        assertThat(ask("what about Pune?", List.of(FOCAL), true).topic()).isEqualTo(Topic.RECOMMEND);
        assertThat(ask("what about Pune?", List.of(), false).topic()).isEqualTo(Topic.UNKNOWN);
    }
}
