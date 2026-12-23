package dev.slotspace.dto.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;
import org.springframework.format.annotation.DateTimeFormat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * The matchmaker's structured panel.
 *
 * <p>Whatever a reader made of the customer's sentence is shown here as
 * editable fields rather than applied silently. The customer can correct any
 * of it, and a correction is used exactly as given, attributed to them and not
 * to a reader.
 */
@Getter
@Setter
public class MatchmakerForm {

    @Size(max = 2000, message = "Please keep the description under 2000 characters")
    private String q;

    private String city;

    @DecimalMin(value = "1.0", message = "Area must be at least 1 sq ft")
    private BigDecimal areaSqft;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate startDate;

    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    private LocalDate endDate;

    @DecimalMin(value = "0.0", message = "A budget cannot be negative")
    private BigDecimal monthlyBudget;

    @DecimalMin(value = "0.0", message = "Height cannot be negative")
    private BigDecimal minHeightFt;

    private Integer palletCount;

    private List<String> goodsCodes = new ArrayList<>();
    private List<String> facilityCodes = new ArrayList<>();

    private Boolean temperatureControlled;
    private Boolean humidityControlled;
    private Boolean hazardous;
    private Boolean needsForklift;

    public boolean hasText() {
        return q != null && !q.isBlank();
    }
}
