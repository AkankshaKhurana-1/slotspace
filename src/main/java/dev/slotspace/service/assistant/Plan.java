package dev.slotspace.service.assistant;

import java.util.List;

/**
 * What a question is about: things to look up, and nothing else. This is all a
 * language model is allowed to decide, so it has no way to state a price, a
 * policy or a free date.
 */
public record Plan(List<Step> steps) {

    /** @param warehouses listed warehouses only; @param articles ids of help articles */
    public record Step(Topic topic, List<Listed> warehouses, List<String> articles) {
        static Step of(Topic topic) {
            return new Step(topic, List.of(), List.of());
        }
    }

    /** A warehouse customers can see. */
    public record Listed(Long id, String slug, String name, String city, String locality)
            implements java.io.Serializable {}

    /**
     * The question and what it may refer back to.
     *
     * @param listed        every warehouse on offer
     * @param focus         the ones the conversation is about, most relevant first
     * @param earlier       earlier questions, oldest first
     * @param searched      whether a search has already been made that this could refine
     */
    public record Asked(String text, List<Listed> listed, List<Listed> focus, List<String> earlier,
                        boolean searched) {}

    static Plan of(Topic topic) {
        return new Plan(List.of(Step.of(topic)));
    }
}
