package dev.slotspace.service.ai;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What a customer asked for, read out of a sentence they typed.
 *
 * <p>Everything here is a <em>requirement</em>. Nothing here describes a
 * warehouse: the extractor never sees the catalogue and so cannot invent a
 * listing, a price or a facility that does not exist. Matching happens
 * afterwards, in Java, against the database.
 *
 * <p>Any field may be null, which means the customer did not say. A null is
 * never filled in with a guess — {@link #assumptions} records anything the
 * reader had to decide, and {@link #unknowns} records what is still missing,
 * so both can be shown to the customer and corrected.
 */
public record ExtractedRequirement(

        /** The original sentence, kept so the customer can see what was read. */
        String originalText,

        ExtractionSource source,

        String city,
        BigDecimal areaSqft,
        LocalDate startDate,
        LocalDate endDate,

        /** Rupees per month the customer is willing to spend, in total. */
        BigDecimal monthlyBudget,

        /** Codes of goods categories, as they exist in the database. */
        Set<String> goodsCodes,

        /** Codes of facilities the customer requires, as they exist in the database. */
        Set<String> facilityCodes,

        BigDecimal minHeightFt,
        Integer palletCount,
        Boolean temperatureControlled,
        Boolean humidityControlled,
        Boolean hazardous,
        Boolean needsForklift,

        /** Decisions the reader made that the customer did not state outright. */
        List<String> assumptions,

        /** Things still missing that would sharpen the match. */
        List<String> unknowns
) implements java.io.Serializable {

    public ExtractedRequirement {
        goodsCodes = ordered(goodsCodes);
        Set<String> wanted = new LinkedHashSet<>(ordered(facilityCodes));
        // These three are listed as facilities in the catalogue, but asking for
        // them is stating a physical need. They move to the hard-requirement
        // flags here, so no reader can leave them behind as a mere preference.
        if (wanted.remove(TEMPERATURE_CONTROL)) {
            temperatureControlled = true;
        }
        if (wanted.remove(HUMIDITY_CONTROL)) {
            humidityControlled = true;
        }
        if (wanted.remove(HAZMAT_CERTIFIED)) {
            hazardous = true;
        }
        facilityCodes = Collections.unmodifiableSet(wanted);
        assumptions = assumptions == null ? List.of() : List.copyOf(assumptions);
        unknowns = unknowns == null ? List.of() : List.copyOf(unknowns);
    }

    /** The same need with the dates left open. */
    public ExtractedRequirement withoutDates() {
        return new ExtractedRequirement(originalText, source, city, areaSqft, null, null, monthlyBudget, goodsCodes,
                facilityCodes, minHeightFt, palletCount, temperatureControlled, humidityControlled, hazardous,
                needsForklift, assumptions, unknowns);
    }

    public static final String TEMPERATURE_CONTROL = "TEMPERATURE_CONTROL";
    public static final String HUMIDITY_CONTROL = "HUMIDITY_CONTROL";
    public static final String HAZMAT_CERTIFIED = "HAZMAT_CERTIFIED";

    /** Facilities the goods cannot do without. These filter; they are never scored. */
    public Set<String> hardFacilityCodes() {
        Set<String> hard = new LinkedHashSet<>();
        if (Boolean.TRUE.equals(temperatureControlled)) {
            hard.add(TEMPERATURE_CONTROL);
        }
        if (Boolean.TRUE.equals(humidityControlled)) {
            hard.add(HUMIDITY_CONTROL);
        }
        if (Boolean.TRUE.equals(hazardous)) {
            hard.add(HAZMAT_CERTIFIED);
        }
        return hard;
    }

    private static Set<String> ordered(Set<String> codes) {
        return codes == null ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(codes));
    }

    /** A copy searching these dates instead, with the reason on the record. */
    public ExtractedRequirement withDates(LocalDate start, LocalDate end, String because) {
        List<String> said = new ArrayList<>(assumptions);
        said.add(because);
        return new ExtractedRequirement(originalText, source, city, areaSqft,
                start, end, monthlyBudget, goodsCodes, facilityCodes,
                minHeightFt, palletCount, temperatureControlled, humidityControlled,
                hazardous, needsForklift, said, unknowns);
    }

    public static Builder builder(String originalText, ExtractionSource source) {
        return new Builder(originalText, source);
    }

    /** True when there is enough to search on at all. */
    public boolean isUsable() {
        return city != null || areaSqft != null || !goodsCodes.isEmpty();
    }

    public boolean hasDates() {
        return startDate != null && endDate != null;
    }

    public long days() {
        return hasDates()
                ? java.time.temporal.ChronoUnit.DAYS.between(startDate, endDate) + 1
                : 0;
    }

    /**
     * This request on top of an earlier one: whatever was said now wins, and
     * whatever was not is carried over. New goods bring their own needs, so the
     * earlier goods' climate and hazard needs go with them.
     */
    public ExtractedRequirement refining(ExtractedRequirement earlier) {
        if (earlier == null) {
            return this;
        }
        boolean sameGoods = goodsCodes.isEmpty();
        boolean sameDates = startDate == null && endDate == null;
        Set<String> facilities = new LinkedHashSet<>(earlier.facilityCodes);
        facilities.addAll(facilityCodes);
        return new ExtractedRequirement(originalText, source,
                city != null ? city : earlier.city,
                areaSqft != null ? areaSqft : earlier.areaSqft,
                sameDates ? earlier.startDate : startDate, sameDates ? earlier.endDate : endDate,
                monthlyBudget != null ? monthlyBudget : earlier.monthlyBudget,
                sameGoods ? earlier.goodsCodes : goodsCodes, facilities,
                minHeightFt != null ? minHeightFt : earlier.minHeightFt,
                palletCount != null ? palletCount : earlier.palletCount,
                temperatureControlled != null || !sameGoods ? temperatureControlled : earlier.temperatureControlled,
                humidityControlled != null || !sameGoods ? humidityControlled : earlier.humidityControlled,
                hazardous != null || !sameGoods ? hazardous : earlier.hazardous,
                needsForklift != null ? needsForklift : earlier.needsForklift,
                assumptions, unknowns);
    }

    /** A copy with the source replaced, used when a live call falls back. */
    public ExtractedRequirement withSource(ExtractionSource replacement) {
        return new ExtractedRequirement(originalText, replacement, city, areaSqft,
                startDate, endDate, monthlyBudget, goodsCodes, facilityCodes,
                minHeightFt, palletCount, temperatureControlled, humidityControlled,
                hazardous, needsForklift, assumptions, unknowns);
    }

    public static final class Builder {
        private final String originalText;
        private final ExtractionSource source;
        private String city;
        private BigDecimal areaSqft;
        private LocalDate startDate;
        private LocalDate endDate;
        private BigDecimal monthlyBudget;
        private final Set<String> goodsCodes = new LinkedHashSet<>();
        private final Set<String> facilityCodes = new LinkedHashSet<>();
        private BigDecimal minHeightFt;
        private Integer palletCount;
        private Boolean temperatureControlled;
        private Boolean humidityControlled;
        private Boolean hazardous;
        private Boolean needsForklift;
        private final List<String> assumptions = new ArrayList<>();
        private final List<String> unknowns = new ArrayList<>();

        private Builder(String originalText, ExtractionSource source) {
            this.originalText = originalText;
            this.source = source;
        }

        public Builder city(String v) { this.city = blankToNull(v); return this; }
        public Builder areaSqft(BigDecimal v) { this.areaSqft = v; return this; }
        public Builder startDate(LocalDate v) { this.startDate = v; return this; }
        public Builder endDate(LocalDate v) { this.endDate = v; return this; }
        public Builder monthlyBudget(BigDecimal v) { this.monthlyBudget = v; return this; }
        public Builder goods(String code) { if (code != null) goodsCodes.add(code); return this; }
        public Builder facility(String code) { if (code != null) facilityCodes.add(code); return this; }
        public Builder minHeightFt(BigDecimal v) { this.minHeightFt = v; return this; }
        public Builder palletCount(Integer v) { this.palletCount = v; return this; }
        public Builder temperatureControlled(Boolean v) { this.temperatureControlled = v; return this; }
        public Builder humidityControlled(Boolean v) { this.humidityControlled = v; return this; }
        public Builder hazardous(Boolean v) { this.hazardous = v; return this; }
        public Builder needsForklift(Boolean v) { this.needsForklift = v; return this; }
        public Builder assumption(String v) { if (v != null) assumptions.add(v); return this; }
        public Builder unknown(String v) { if (v != null) unknowns.add(v); return this; }

        public ExtractedRequirement build() {
            return new ExtractedRequirement(originalText, source, city, areaSqft,
                    startDate, endDate, monthlyBudget, goodsCodes, facilityCodes,
                    minHeightFt, palletCount, temperatureControlled, humidityControlled,
                    hazardous, needsForklift, assumptions, unknowns);
        }

        private static String blankToNull(String v) {
            return (v == null || v.isBlank()) ? null : v.trim();
        }
    }
}
