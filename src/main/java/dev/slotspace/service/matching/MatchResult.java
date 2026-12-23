package dev.slotspace.service.matching;

import dev.slotspace.service.ai.ExtractedRequirement;

import java.util.List;

/**
 * Everything one matchmaker run produced: what was understood, what was
 * recommended, and what was ruled out.
 *
 * @param considered how many listed warehouses were examined in all
 * @param excluded   those ruled out, each with its reason
 * @param blockers   why there are no matches at all, when there are none
 */
public record MatchResult(
        ExtractedRequirement requirement,
        List<WarehouseMatch> matches,
        int considered,
        List<ExcludedWarehouse> excluded,
        List<String> blockers
) {

    public boolean isEmpty() {
        return matches.isEmpty();
    }

    public boolean hasExclusions() {
        return !excluded.isEmpty();
    }
}
