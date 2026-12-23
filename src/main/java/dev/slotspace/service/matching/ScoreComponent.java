package dev.slotspace.service.matching;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * One weighted factor in a recommendation, with the sentence that explains it.
 *
 * <p>Every component a customer is shown carries its own explanation, so a
 * ranking is never just a number: each part of it can be read, argued with and
 * checked against the listing.
 *
 * @param raw         this factor on its own, 0 to 1
 * @param weight      its share of the total, from configuration
 * @param explanation plain words, shown to the customer
 * @param informative false when the customer said nothing about this factor,
 *                    so it scores the same for every candidate and changes no
 *                    ranking; the page says as much rather than implying the
 *                    factor did work it did not do
 */
public record ScoreComponent(
        String name,
        BigDecimal raw,
        BigDecimal weight,
        String explanation,
        boolean informative
) {

    public static ScoreComponent of(String name, double raw, BigDecimal weight,
                                    String explanation) {
        return new ScoreComponent(name, BigDecimal.valueOf(raw).setScale(4, RoundingMode.HALF_UP),
                weight, explanation, true);
    }

    /** A factor the customer did not speak to: scored flat, and labelled. */
    public static ScoreComponent neutral(String name, double raw, BigDecimal weight,
                                         String explanation) {
        return new ScoreComponent(name, BigDecimal.valueOf(raw).setScale(4, RoundingMode.HALF_UP),
                weight, explanation, false);
    }

    /** The contribution this factor makes to the total, 0 to {@code weight}. */
    public BigDecimal weighted() {
        return raw.multiply(weight).setScale(4, RoundingMode.HALF_UP);
    }

    public int rawPercent() {
        return raw.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).intValue();
    }

    public int weightPercent() {
        return weight.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP).intValue();
    }
}
