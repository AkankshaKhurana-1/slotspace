package dev.slotspace.domain.enums;

/**
 * Where structured requirements came from. Surfaced in the UI so a
 * deterministic local fallback is never presented as a live AI result.
 */
public enum ExtractionSource {
    LLM("AI language model"),
    RULE_BASED_FALLBACK("Local rule-based extraction (AI not configured)");

    private final String label;

    ExtractionSource(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
