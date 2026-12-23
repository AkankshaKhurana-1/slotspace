package dev.slotspace.dto.request;

import dev.slotspace.domain.enums.AccessPath;
import dev.slotspace.domain.enums.ZoneStatus;
import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** Creating or editing one zone. */
@Getter
@Setter
public class ZoneForm {

    private Long id;

    @NotBlank(message = "Give the zone a short code, such as A1")
    @Size(max = 24)
    private String code;

    @NotBlank(message = "Name the zone so customers can picture it")
    @Size(max = 160)
    private String name;

    @NotNull(message = "Length is needed")
    @DecimalMin(value = "1.0", message = "Length must be above zero")
    private BigDecimal lengthFt;

    @NotNull(message = "Width is needed")
    @DecimalMin(value = "1.0", message = "Width must be above zero")
    private BigDecimal widthFt;

    @NotNull(message = "Clear height is needed")
    @DecimalMin(value = "1.0", message = "Height must be above zero")
    private BigDecimal heightFt;

    @NotNull(message = "Usable area is needed")
    @DecimalMin(value = "1.0", message = "Usable area must be above zero")
    private BigDecimal usableAreaSqft;

    @Min(value = 0, message = "Pallet capacity cannot be negative")
    private Integer palletCapacity;

    @Min(0) @Max(20)
    private int floorLevel = 0;

    @NotNull
    private AccessPath accessPath = AccessPath.AISLE;

    @NotNull(message = "Set a rate")
    @DecimalMin(value = "0.01", message = "The rate must be above zero")
    private BigDecimal pricePerSqftMonth;

    @Min(value = 1, message = "A minimum stay of at least one day")
    private int minBookingDays = 30;

    @NotNull
    private ZoneStatus status = ZoneStatus.ACTIVE;

    private boolean temperatureControlled;
    private boolean humidityControlled;

    // position on the floor plan, in feet from the top-left corner
    @DecimalMin("0.0") private BigDecimal layoutX = BigDecimal.ZERO;
    @DecimalMin("0.0") private BigDecimal layoutY = BigDecimal.ZERO;
    private BigDecimal layoutRotation = BigDecimal.ZERO;

    private List<Long> allowedGoodsIds = new ArrayList<>();

    /** A zone cannot offer more usable area than its own footprint. */
    @AssertTrue(message = "Usable area cannot exceed length × width")
    public boolean isAreaWithinFootprint() {
        if (lengthFt == null || widthFt == null || usableAreaSqft == null) return true;
        return usableAreaSqft.compareTo(lengthFt.multiply(widthFt)) <= 0;
    }
}
