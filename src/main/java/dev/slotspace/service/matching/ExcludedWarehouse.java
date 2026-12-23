package dev.slotspace.service.matching;

/**
 * A warehouse that was considered and ruled out, with the reason.
 *
 * <p>Kept and shown on purpose. A recommender that silently drops candidates
 * is impossible to check; one that says "seven were excluded, and here is why
 * each one was" can be argued with.
 */
public record ExcludedWarehouse(String name, String city, String reason) {}
