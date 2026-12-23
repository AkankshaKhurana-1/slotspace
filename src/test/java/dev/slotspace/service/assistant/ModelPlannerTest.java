package dev.slotspace.service.assistant;

import dev.slotspace.config.SlotSpaceProperties;
import dev.slotspace.service.assistant.ModelPlanner.Reply;
import dev.slotspace.service.assistant.ModelPlanner.StepReply;
import dev.slotspace.service.assistant.Plan.Listed;
import dev.slotspace.service.payment.PaymentMode;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A model's choice is only ever a choice from our lists. */
class ModelPlannerTest {

    private final SlotSpaceProperties properties = new SlotSpaceProperties();
    private final HelpLibrary help = new HelpLibrary(dev.slotspace.service.PlatformSettings.of(properties), new PaymentMode(properties));
    private final Listed real = new Listed(1L, "real", "Real Store", "Pune", null);

    private Plan check(StepReply... steps) {
        return ModelPlanner.checked(new Reply(Arrays.asList(steps)), List.of(real), help);
    }

    @Test
    void inventedWarehousesArticlesAndTopicsAreDropped() {
        assertThat(check(new StepReply("PRICE", List.of("imaginary", "real"), null)).steps())
                .containsExactly(new Plan.Step(Topic.PRICE, List.of(real), List.of()));
        assertThat(check(new StepReply("HELP", null, List.of("free-money"))).steps())
                .containsExactly(Plan.Step.of(Topic.UNKNOWN));
        assertThat(check(new StepReply("DELETE_EVERYTHING", null, null)).steps())
                .containsExactly(Plan.Step.of(Topic.UNKNOWN));
        assertThat(check().steps()).containsExactly(Plan.Step.of(Topic.UNKNOWN));
        assertThat(check((StepReply) null).steps()).containsExactly(Plan.Step.of(Topic.UNKNOWN));
    }

    @Test
    void anAnswerIsNotDilutedAndLongListsAreCut() {
        assertThat(check(new StepReply("unknown", null, null), new StepReply(" help ", null, List.of("escrow"))).steps())
                .containsExactly(new Plan.Step(Topic.HELP, List.of(), List.of("escrow")));
        StepReply a = new StepReply("GOODS", null, null);
        assertThat(check(a, a, new StepReply("PRICE", null, null), new StepReply("COMPARE", null, null)).steps()).hasSize(2);
    }
}
