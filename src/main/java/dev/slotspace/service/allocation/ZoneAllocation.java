package dev.slotspace.service.allocation;

import dev.slotspace.domain.WarehouseZone;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * The verdict for one zone against one request, with every reason it failed
 * and, when it passes, how well it fits.
 *
 * @param spareAreaSqft usable area left over if this zone were taken
 * @param utilisation   share of the zone the consignment would use, 0..1
 */
public record ZoneAllocation(
        WarehouseZone zone,
        boolean feasible,
        List<RejectionReason> rejections,
        BigDecimal spareAreaSqft,
        BigDecimal utilisation,
        BigDecimal estimatedPrice
) {
    public static ZoneAllocation rejected(WarehouseZone zone, List<RejectionReason> reasons) {
        return new ZoneAllocation(zone, false, List.copyOf(reasons),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    public static ZoneAllocation allow(WarehouseZone zone,
                                       BigDecimal requestedArea,
                                       BigDecimal price) {
        BigDecimal spare = zone.getUsableAreaSqft().subtract(requestedArea)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal utilisation = requestedArea
                .divide(zone.getUsableAreaSqft(), 4, RoundingMode.HALF_UP);
        return new ZoneAllocation(zone, true, List.of(), spare, utilisation, price);
    }

    /** For someone who has not given dates yet: too short a stay is no reason to call a zone taken. */
    public boolean feasibleForLongEnough() {
        return rejections.stream().allMatch(RejectionReason.BELOW_MIN_DURATION::equals);
    }

    public String firstReason() {
        return rejections.isEmpty() ? null : rejections.get(0).message();
    }

    /**
     * A tighter fit wastes less of the owner's floor, so it ranks first among
     * otherwise equal zones.
     */
    public BigDecimal fitScore() {
        return feasible ? utilisation : BigDecimal.ZERO;
    }
}
