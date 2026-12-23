package dev.slotspace.assistant;

import dev.slotspace.config.SlotSpaceProperties;
import dev.slotspace.service.ai.ExtractedRequirement;
import dev.slotspace.service.ai.ExtractionSource;
import dev.slotspace.service.assistant.HelpLibrary;
import dev.slotspace.service.payment.PaymentMode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class ApprovedAnswersTest {

    @Test
    void policiesQuoteTheRunningSettings() {
        SlotSpaceProperties p = new SlotSpaceProperties();
        p.getBooking().setCancellationFreeHours(72);
        p.getBooking().setPaymentWindowHours(24);
        HelpLibrary help = new HelpLibrary(dev.slotspace.service.PlatformSettings.of(p), new PaymentMode(p));
        assertThat(help.find("cancellation").orElseThrow().answer()).contains("at least 72 hours");
        assertThat(help.find("how-to-book").orElseThrow().answer()).contains("normally 24 hours");
        assertThat(help.all()).allSatisfy(a -> assertThat(a.answer()).doesNotContain("{", "}"));
    }

    @Test
    void articleIdsAreUnique() {
        assertThat(HelpFixture.library().all()).extracting(HelpLibrary.Article::id).doesNotHaveDuplicates();
    }

    @Test
    void aFollowUpKeepsWhatItDoesNotChange() {
        ExtractedRequirement first = ExtractedRequirement.builder("", ExtractionSource.RULE_BASED).city("Pune")
                .areaSqft(BigDecimal.valueOf(900)).goods("FROZEN_GOODS").temperatureControlled(true)
                .startDate(LocalDate.of(2027, 1, 1)).endDate(LocalDate.of(2027, 2, 1)).build();
        ExtractedRequirement moved = ExtractedRequirement.builder("", ExtractionSource.RULE_BASED)
                .city("Ludhiana").build().refining(first);
        assertThat(moved.city()).isEqualTo("Ludhiana");
        assertThat(moved.areaSqft()).isEqualByComparingTo("900");
        assertThat(moved.goodsCodes()).containsExactly("FROZEN_GOODS");
        assertThat(moved.temperatureControlled()).isTrue();
        assertThat(moved.endDate()).isEqualTo("2027-02-01");

        ExtractedRequirement otherGoods = ExtractedRequirement.builder("", ExtractionSource.RULE_BASED)
                .goods("MACHINERY").build().refining(first);
        assertThat(otherGoods.goodsCodes()).containsExactly("MACHINERY");
        assertThat(otherGoods.temperatureControlled()).as("machinery does not inherit the frozen goods' needs").isNull();
    }
}
