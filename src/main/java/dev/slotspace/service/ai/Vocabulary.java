package dev.slotspace.service.ai;

import java.util.List;

/**
 * The goods categories and facilities that actually exist in this database.
 *
 * <p>Both readers are given this list and may only return codes from it. That
 * is what stops a language model from inventing a facility the platform does
 * not offer, or a category no owner has ever listed: a code outside this
 * vocabulary is discarded rather than shown.
 *
 * @param goods      code and name of every active goods category
 * @param facilities code and name of every active facility
 * @param cities     cities that have at least one listed warehouse
 */
public record Vocabulary(List<Term> goods, List<Term> facilities, List<String> cities) {

    public record Term(String code, String name) {}

    public boolean hasGoods(String code) {
        return code != null && goods.stream().anyMatch(t -> t.code().equalsIgnoreCase(code));
    }

    public boolean hasFacility(String code) {
        return code != null && facilities.stream().anyMatch(t -> t.code().equalsIgnoreCase(code));
    }

    /** The canonical spelling of a city we actually serve, or null. */
    public String matchCity(String candidate) {
        if (candidate == null || candidate.isBlank()) {
            return null;
        }
        String needle = candidate.trim();
        return cities.stream()
                .filter(c -> c.equalsIgnoreCase(needle))
                .findFirst()
                .orElse(null);
    }

    public String goodsList() {
        return goods.stream().map(t -> t.code() + " (" + t.name() + ")")
                .reduce((a, b) -> a + ", " + b).orElse("");
    }

    public String facilityList() {
        return facilities.stream().map(t -> t.code() + " (" + t.name() + ")")
                .reduce((a, b) -> a + ", " + b).orElse("");
    }
}
