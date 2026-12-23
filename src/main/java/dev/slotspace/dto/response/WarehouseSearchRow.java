package dev.slotspace.dto.response;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * One result on the explore page. The figures describe the zones that matched
 * the filter, not the warehouse as a whole, so "from ₹x" is a price you can
 * actually book.
 */
public record WarehouseSearchRow(
        Long id,
        String slug,
        String name,
        String city,
        String state,
        String locality,
        String warehouseType,
        boolean verified,
        String locationPrecision,
        BigDecimal latitude,
        BigDecimal longitude,
        BigDecimal ratingAverage,
        int ratingCount,
        String primaryImageUrl,
        int matchingZones,
        BigDecimal smallestZoneSqft,
        BigDecimal largestZoneSqft,
        BigDecimal lowestPricePerSqft,
        BigDecimal maxHeightFt,
        Double distanceKm
) {

    public boolean hasRating() {
        return ratingCount > 0;
    }

    public String ratingText() {
        return hasRating() ? ratingAverage.setScale(1, RoundingMode.HALF_UP).toPlainString() : "—";
    }

    public boolean hasImage() {
        return primaryImageUrl != null && !primaryImageUrl.isBlank();
    }

    public boolean approximateLocation() {
        return !"VERIFIED".equals(locationPrecision);
    }

    public String distanceText() {
        if (distanceKm == null) return null;
        return distanceKm < 10
                ? String.format("%.1f km away", distanceKm)
                : String.format("%.0f km away", distanceKm);
    }

    /** Indicative monthly cost of the smallest matching zone. */
    public BigDecimal fromMonthly() {
        if (lowestPricePerSqft == null || smallestZoneSqft == null) return null;
        return lowestPricePerSqft.multiply(smallestZoneSqft).setScale(0, RoundingMode.HALF_UP);
    }
}
