package dev.slotspace.dto.response;

import dev.slotspace.service.allocation.RejectionReason;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * One zone as the detail page shows it. When the visitor has given dates and an
 * area, {@code state} carries the allocation engine's verdict and
 * {@code reasons} says why a zone was refused — never a bare "unavailable".
 */
public record ZoneView(
        Long id,
        String code,
        String name,
        BigDecimal lengthFt,
        BigDecimal widthFt,
        BigDecimal heightFt,
        BigDecimal usableAreaSqft,
        Integer palletCapacity,
        int floorLevel,
        String accessPath,
        BigDecimal pricePerSqftMonth,
        int minBookingDays,
        List<String> allowedGoods,
        // layout, in feet, for the 2D plan and the 3D view
        BigDecimal layoutX,
        BigDecimal layoutY,
        BigDecimal layoutRotation,
        // verdict
        String state,            // AVAILABLE | HELD | PENDING | UNAVAILABLE | INACTIVE
        List<String> reasons,
        BigDecimal estimatedPrice,
        BigDecimal utilisationPct
) {

    public boolean available()   { return "AVAILABLE".equals(state); }
    public boolean held()        { return "HELD".equals(state); }
    public boolean pending()     { return "PENDING".equals(state); }
    public boolean unavailable() { return "UNAVAILABLE".equals(state) || "INACTIVE".equals(state); }

    public String stateLabel() {
        return switch (state) {
            case "AVAILABLE"   -> "Available";
            case "HELD"        -> "Booked";
            case "PENDING"     -> "Request pending";
            case "INACTIVE"    -> "Not offered";
            // Closed by the owner is not a poor fit.
            default            -> reasons.equals(List.of(RejectionReason.OWNER_BLACKOUT.message()))
                    ? "Not available" : "Does not fit";
        };
    }

    public String monthlyPrice() {
        if (pricePerSqftMonth == null || usableAreaSqft == null) return null;
        return pricePerSqftMonth.multiply(usableAreaSqft).setScale(0, RoundingMode.HALF_UP).toPlainString();
    }

    public String dimensions() {
        if (lengthFt == null || widthFt == null) return null;
        return trim(lengthFt) + " × " + trim(widthFt) + " ft";
    }

    private String trim(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
