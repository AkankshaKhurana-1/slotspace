package dev.slotspace.dto.response;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** One of the owner's warehouses, with the figures they manage it by. */
public record OwnerWarehouseRow(
        Long id,
        String slug,
        String name,
        String city,
        String status,
        String statusLabel,
        int zoneCount,
        int activeZones,
        int heldZones,
        BigDecimal usableAreaSqft,
        BigDecimal lowestPrice
) {
    /** Share of active zones currently held, 0–100. */
    public int occupancyPct() {
        if (activeZones == 0) return 0;
        return BigDecimal.valueOf(heldZones * 100L)
                .divide(BigDecimal.valueOf(activeZones), 0, RoundingMode.HALF_UP).intValue();
    }

    public boolean live() { return "VERIFIED".equals(status); }
    public boolean awaitingReview() { return "PENDING_VERIFICATION".equals(status); }

    public String tone() {
        return switch (status) {
            case "VERIFIED" -> "ok";
            case "PENDING_VERIFICATION", "CHANGES_REQUESTED" -> "pending";
            case "REJECTED", "SUSPENDED" -> "off";
            default -> "off";
        };
    }
}
