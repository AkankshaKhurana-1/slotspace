package dev.slotspace.dto.request;

import dev.slotspace.domain.enums.AccessPath;
import dev.slotspace.domain.enums.WarehouseType;
import lombok.Getter;
import lombok.Setter;
import org.springframework.format.annotation.DateTimeFormat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Everything the explore page can narrow by. Every field is optional; an unset
 * field removes that filter rather than defaulting to a value that would
 * silently exclude listings.
 */
@Getter
@Setter
public class WarehouseSearchFilter {

    // -- where ---------------------------------------------------------
    private String q;                      // 1  free text over name, city, locality
    private String city;                   // 2
    private String state;                  // 3
    private String pincode;                // 4
    private BigDecimal nearLat;            // 5  with nearLng and radiusKm
    private BigDecimal nearLng;
    private Integer radiusKm;              // 6

    // -- the building --------------------------------------------------
    private WarehouseType type;            // 7
    private Boolean verifiedOnly;          // 8
    private BigDecimal minRating;          // 9
    private List<Long> facilityIds = new ArrayList<>();   // 10 (all must be present)

    // -- the space -----------------------------------------------------
    private BigDecimal minArea;            // 11 a single zone must offer this
    private BigDecimal maxArea;            // 12
    private BigDecimal minHeightFt;        // 13
    private Integer minPallets;            // 14
    private AccessPath accessPath;         // 15
    private Integer floorLevel;            // 16

    // -- the goods -----------------------------------------------------
    private List<Long> goodsCategoryIds = new ArrayList<>();  // 17
    private Boolean temperatureControlled;  // 18
    private Boolean humidityControlled;     // 19
    private Boolean hazmatCertified;        // 20

    // -- money ---------------------------------------------------------
    private BigDecimal minPricePerSqft;    // 21
    private BigDecimal maxPricePerSqft;    // 22
    private BigDecimal monthlyBudget;      // 23 budget for the whole booking per month

    // -- time ----------------------------------------------------------
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate availableFrom;       // 24
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate availableTo;         // 25
    private Integer durationDays;          // 26 must meet the zone's minimum stay

    // -- presentation ---------------------------------------------------
    private String sort = "relevance";
    private int page = 0;
    private String view = "list";

    public boolean isEmpty() {
        return blank(q) && blank(city) && blank(state) && blank(pincode)
                && nearLat == null && nearLng == null
                && type == null && !Boolean.TRUE.equals(verifiedOnly) && minRating == null
                && facilityIds.isEmpty() && goodsCategoryIds.isEmpty()
                && minArea == null && maxArea == null && minHeightFt == null
                && minPallets == null && accessPath == null && floorLevel == null
                && !Boolean.TRUE.equals(temperatureControlled)
                && !Boolean.TRUE.equals(humidityControlled)
                && !Boolean.TRUE.equals(hazmatCertified)
                && minPricePerSqft == null && maxPricePerSqft == null && monthlyBudget == null
                && availableFrom == null && availableTo == null && durationDays == null;
    }

    /** How many filters are in force, for the "N filters applied" chip. */
    public int activeCount() {
        int n = 0;
        if (!blank(q)) n++;
        if (!blank(city)) n++;
        if (!blank(state)) n++;
        if (!blank(pincode)) n++;
        if (nearLat != null && nearLng != null) n++;
        if (type != null) n++;
        if (Boolean.TRUE.equals(verifiedOnly)) n++;
        if (minRating != null) n++;
        n += facilityIds.size();
        n += goodsCategoryIds.size();
        if (minArea != null) n++;
        if (maxArea != null) n++;
        if (minHeightFt != null) n++;
        if (minPallets != null) n++;
        if (accessPath != null) n++;
        if (floorLevel != null) n++;
        if (Boolean.TRUE.equals(temperatureControlled)) n++;
        if (Boolean.TRUE.equals(humidityControlled)) n++;
        if (Boolean.TRUE.equals(hazmatCertified)) n++;
        if (minPricePerSqft != null) n++;
        if (maxPricePerSqft != null) n++;
        if (monthlyBudget != null) n++;
        if (availableFrom != null) n++;
        if (availableTo != null) n++;
        if (durationDays != null) n++;
        return n;
    }

    /** The effective stay, taken from the dates when a duration is not given. */
    public Integer effectiveDurationDays() {
        if (durationDays != null) return durationDays;
        if (availableFrom != null && availableTo != null && !availableTo.isBefore(availableFrom)) {
            return (int) (availableTo.toEpochDay() - availableFrom.toEpochDay()) + 1;
        }
        return null;
    }

    public boolean hasDateWindow() {
        return availableFrom != null && availableTo != null && !availableTo.isBefore(availableFrom);
    }

    public boolean hasGeo() {
        return nearLat != null && nearLng != null;
    }

    public int radiusKmOrDefault() {
        return radiusKm == null || radiusKm <= 0 ? 25 : Math.min(radiusKm, 500);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
