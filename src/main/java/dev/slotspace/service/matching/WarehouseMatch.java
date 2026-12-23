package dev.slotspace.service.matching;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * One recommendation: a real warehouse, a real zone inside it that can
 * physically take the consignment, the price that follows from the owner's own
 * rate, and the reasoning that put it where it is in the list.
 *
 * <p>Nothing here is written by a language model. Every field is read from the
 * database or computed in Java, which is why a recommendation can be checked
 * against the listing it names.
 */
public record WarehouseMatch(
        Long warehouseId,
        String slug,
        String name,
        String city,
        String locality,
        String warehouseType,
        BigDecimal ratingAverage,
        int ratingCount,
        boolean verified,
        String imageUrl,

        Long zoneId,
        String zoneCode,
        String zoneName,
        BigDecimal zoneAreaSqft,
        BigDecimal zoneHeightFt,
        BigDecimal pricePerSqftMonth,

        /** For the area and dates asked for, at the owner's listed rate. */
        BigDecimal estimatedTotal,
        BigDecimal estimatedMonthly,
        BigDecimal utilisationPct,

        BigDecimal score,
        List<ScoreComponent> components,

        /** The one sentence that most explains this position in the list. */
        String headline,

        /** Honest caveats: over budget, different city, no reviews yet. */
        List<String> caveats
) {

    public int scorePercent() {
        return score.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).intValue();
    }

    public String place() {
        return (locality == null || locality.isBlank()) ? city : locality + ", " + city;
    }

    public boolean hasReviews() {
        return ratingCount > 0;
    }
}
