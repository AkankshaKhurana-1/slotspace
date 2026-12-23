package dev.slotspace.dto.response;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** Everything the public detail page renders. No entity reaches the template. */
public record WarehouseDetailView(
        Long id,
        String slug,
        String name,
        String description,
        String warehouseType,
        String ownerCompany,
        // location
        String locality,
        String city,
        String state,
        String pincode,
        BigDecimal latitude,
        BigDecimal longitude,
        boolean exactAddressVisible,
        String addressLine,
        boolean approximateLocation,
        // the building
        BigDecimal totalAreaSqft,
        BigDecimal usableAreaSqft,
        boolean verified,
        String verifiedOn,
        BigDecimal ratingAverage,
        int ratingCount,
        List<String> facilities,
        List<String> securityFacilities,
        List<String> supportedGoods,
        List<Photo> photos,
        // zones
        List<ZoneView> zones,
        // the floor plan's extent in feet, so the plan and the 3D view can scale
        BigDecimal planWidthFt,
        BigDecimal planDepthFt
) {

    public boolean hasRating() { return ratingCount > 0; }

    public String ratingText() {
        return hasRating() ? ratingAverage.setScale(1, RoundingMode.HALF_UP).toPlainString() : "—";
    }

    public record Photo(String url, String caption) {}

    public boolean hasImages() { return !photos.isEmpty(); }

    public long availableZones() {
        return zones.stream().filter(ZoneView::available).count();
    }

    public String place() {
        return (locality == null || locality.isBlank()) ? city : locality + ", " + city;
    }

    public BigDecimal lowestPrice() {
        return zones.stream().map(ZoneView::pricePerSqftMonth)
                .filter(p -> p != null).min(BigDecimal::compareTo).orElse(null);
    }
}
