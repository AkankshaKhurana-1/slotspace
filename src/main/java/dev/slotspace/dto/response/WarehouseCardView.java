package dev.slotspace.dto.response;

import java.math.BigDecimal;

/**
 * Everything a listing card shows, assembled inside a read transaction.
 *
 * <p>Templates are rendered after the session closes (open-in-view is off), so
 * views never receive entities with lazy associations.
 */
public record WarehouseCardView(
        Long id,
        String slug,
        String name,
        String city,
        String locality,
        String warehouseType,
        BigDecimal usableAreaSqft,
        int zoneCount,
        BigDecimal smallestZoneSqft,
        BigDecimal largestZoneSqft,
        BigDecimal fromPricePerSqftMonth,
        BigDecimal ratingAverage,
        int ratingCount,
        boolean verified,
        String primaryImageUrl,
        boolean saved,
        Integer matchPercent,
        String matchExplanation
) {
    public String shortLocation() {
        return (locality == null || locality.isBlank()) ? city : locality + ", " + city;
    }

    public boolean hasRating() {
        return ratingCount > 0;
    }

    public WarehouseCardView withMatch(Integer percent, String explanation) {
        return new WarehouseCardView(id, slug, name, city, locality, warehouseType,
                usableAreaSqft, zoneCount, smallestZoneSqft, largestZoneSqft,
                fromPricePerSqftMonth, ratingAverage, ratingCount, verified,
                primaryImageUrl, saved, percent, explanation);
    }

    public WarehouseCardView withSaved(boolean isSaved) {
        return new WarehouseCardView(id, slug, name, city, locality, warehouseType,
                usableAreaSqft, zoneCount, smallestZoneSqft, largestZoneSqft,
                fromPricePerSqftMonth, ratingAverage, ratingCount, verified,
                primaryImageUrl, isSaved, matchPercent, matchExplanation);
    }
}
