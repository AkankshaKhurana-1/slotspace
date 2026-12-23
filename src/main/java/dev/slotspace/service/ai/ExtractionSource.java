package dev.slotspace.service.ai;

/**
 * Where a set of requirements came from. This travels with the result and is
 * shown to the customer, because a local keyword reading of their sentence is
 * not the same thing as a language model reading it, and must never be
 * presented as though it were.
 */
public enum ExtractionSource {

    /** A language model was called and answered. */
    LANGUAGE_MODEL("AI", "Read by a language model."),

    /**
     * No model is configured, so the sentence was read by local keyword rules.
     * Useful for development and for running the platform without an AI
     * provider; it is not an AI result and is never labelled as one.
     */
    RULE_BASED("Local rules",
            "No language model is configured, so this was read by local keyword rules, "
            + "not by AI. It understands less than a model would."),

    /**
     * A model was configured but the call failed, so the local rules answered
     * instead. The customer is told, rather than being shown a silent downgrade.
     */
    RULE_BASED_AFTER_FAILURE("Local rules (AI unavailable)",
            "The language model could not be reached, so this was read by local "
            + "keyword rules instead. It understands less than a model would."),

    /**
     * The customer filled the fields in themselves. Nothing was interpreted, so
     * there is nothing to attribute to a reader of any kind.
     */
    CUSTOMER_EDITED("Your own entries",
            "These are the values you entered, used exactly as given.");

    private final String label;
    private final String explanation;

    ExtractionSource(String label, String explanation) {
        this.label = label;
        this.explanation = explanation;
    }

    public String label() {
        return label;
    }

    public String explanation() {
        return explanation;
    }

    public boolean isLive() {
        return this == LANGUAGE_MODEL;
    }
}
