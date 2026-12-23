package dev.slotspace.dto.request;

import dev.slotspace.domain.enums.WarehouseType;
import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** Creating or editing a warehouse. */
@Getter
@Setter
public class WarehouseForm {

    private Long id;

    @NotBlank(message = "Give the warehouse a name")
    @Size(max = 180)
    private String name;

    @Size(max = 4000)
    private String description;

    @NotNull(message = "Choose a type")
    private WarehouseType warehouseType = WarehouseType.GENERAL;

    @NotBlank(message = "The street address is needed")
    @Size(max = 255)
    private String addressLine1;

    @Size(max = 255)
    private String addressLine2;

    @Size(max = 120)
    private String locality;

    @NotBlank(message = "Which city?")
    @Size(max = 120)
    private String city;

    @NotBlank(message = "Which state?")
    @Size(max = 120)
    private String state;

    @NotNull(message = "A PIN code is six digits")
    @Pattern(regexp = "^\\s*[1-9][0-9]{5}\\s*$", message = "A PIN code is six digits")
    private String pincode;

    @DecimalMin(value = "-90.0") @DecimalMax(value = "90.0")
    private BigDecimal latitude;

    @DecimalMin(value = "-180.0") @DecimalMax(value = "180.0")
    private BigDecimal longitude;

    @NotNull(message = "Total floor area is needed")
    @DecimalMin(value = "1.0", message = "Total area must be above zero")
    @DecimalMax(value = "99999999", message = "That area is too large")
    private BigDecimal totalAreaSqft;

    @NotNull(message = "Usable area is needed")
    @DecimalMin(value = "1.0", message = "Usable area must be above zero")
    @DecimalMax(value = "99999999", message = "That area is too large")
    private BigDecimal usableAreaSqft;

    private List<Long> facilityIds = new ArrayList<>();
    private List<Long> goodsCategoryIds = new ArrayList<>();

    /** Usable area cannot exceed the total; the database enforces this too. */
    @AssertTrue(message = "Usable area cannot be larger than the total area")
    public boolean isAreaConsistent() {
        return totalAreaSqft == null || usableAreaSqft == null
                || usableAreaSqft.compareTo(totalAreaSqft) <= 0;
    }
}
