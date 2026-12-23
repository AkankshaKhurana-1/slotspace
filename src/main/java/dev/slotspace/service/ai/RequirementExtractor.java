package dev.slotspace.service.ai;

/**
 * Reads a customer's sentence into a set of requirements.
 *
 * <p>An implementation is given the {@link Vocabulary} of codes that exist and
 * may return no others. It is never given the warehouse catalogue, so it cannot
 * recommend, describe or invent a listing; it only says what the customer asked
 * for. Choosing warehouses is the matcher's job, in Java, against the database.
 */
public interface RequirementExtractor {

    /** Which kind of reading this produces, for labelling the result. */
    ExtractionSource source();

    /** True when this extractor can run at all right now. */
    boolean isAvailable();

    ExtractedRequirement extract(String text, Vocabulary vocabulary);
}
