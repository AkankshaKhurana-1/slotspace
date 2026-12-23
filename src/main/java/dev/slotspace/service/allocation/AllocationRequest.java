package dev.slotspace.service.allocation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

/**
 * What a customer physically needs. Area alone is not enough: goods, access and
 * dates all decide whether a zone can actually hold the consignment.
 *
 * @param areaSqft          floor area the goods need
 * @param startDate         first day of occupancy
 * @param endDate           last day of occupancy, inclusive
 * @param goodsCategoryId   null when the customer has not said what they store
 * @param palletCount       null when the load is not palletised
 * @param requiredFacilityCodes facilities that must be present, e.g. CCTV
 * @param requiresForkliftAccess true for palletised or heavy loads
 * @param minHeightFt       null unless the goods need clearance
 */
public record AllocationRequest(
        BigDecimal areaSqft,
        LocalDate startDate,
        LocalDate endDate,
        Long goodsCategoryId,
        Integer palletCount,
        Set<String> requiredFacilityCodes,
        boolean requiresForkliftAccess,
        BigDecimal minHeightFt
) {
    public static AllocationRequest of(BigDecimal areaSqft, LocalDate start, LocalDate end) {
        return new AllocationRequest(areaSqft, start, end, null, null, Set.of(), false, null);
    }

    public long days() {
        return java.time.temporal.ChronoUnit.DAYS.between(startDate, endDate) + 1;
    }
}
