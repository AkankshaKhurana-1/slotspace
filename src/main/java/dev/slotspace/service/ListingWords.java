package dev.slotspace.service;

import dev.slotspace.domain.Facility;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseZone;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** How a listing's facts are put into words, the same wherever they are shown. */
public final class ListingWords {

    private ListingWords() {
    }

    public static Set<String> facilityNames(Warehouse w) {
        return w.getFacilities().stream().map(Facility::getName).sorted()
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** Climate belongs to a zone, not a building, so the zones are named. */
    public static String climate(List<WarehouseZone> z, Predicate<WarehouseZone> test) {
        List<String> with = z.stream().filter(test).map(WarehouseZone::getCode).toList();
        return with.isEmpty() ? "no zone has it" : with.size() == z.size() ? "every zone"
                : "only " + (with.size() == 1 ? "zone " : "zones ") + joined(with);
    }

    public static String rateRange(List<WarehouseZone> z) {
        if (z.isEmpty()) {
            return "-";
        }
        String low = plain(least(z, WarehouseZone::getPricePerSqftMonth));
        String high = plain(most(z, WarehouseZone::getPricePerSqftMonth));
        return low.equals(high) ? "₹" + low : "₹" + low + " to ₹" + high;
    }

    public static String rating(Warehouse w) {
        return w.getRatingCount() == 0 ? "no reviews yet" : w.getRatingAverage().setScale(1, RoundingMode.HALF_UP)
                + " out of 5 from " + w.getRatingCount() + (w.getRatingCount() == 1 ? " review" : " reviews");
    }

    public static BigDecimal least(List<WarehouseZone> z, Function<WarehouseZone, BigDecimal> f) {
        return z.stream().map(f).min(Comparator.naturalOrder()).orElse(BigDecimal.ZERO);
    }

    public static BigDecimal most(List<WarehouseZone> z, Function<WarehouseZone, BigDecimal> f) {
        return z.stream().map(f).max(Comparator.naturalOrder()).orElse(BigDecimal.ZERO);
    }

    public static String joined(Collection<String> items) {
        if (items.isEmpty()) {
            return "none recorded";
        }
        List<String> l = List.copyOf(items);
        return l.size() == 1 ? l.get(0)
                : String.join(", ", l.subList(0, l.size() - 1)) + " and " + l.get(l.size() - 1);
    }

    public static String number(BigDecimal v) {
        return java.text.NumberFormat.getNumberInstance(new Locale("en", "IN"))
                .format(v.setScale(0, RoundingMode.HALF_UP));
    }

    public static String plain(BigDecimal v) {
        BigDecimal s = v.stripTrailingZeros();
        return (s.scale() <= 0 ? s.setScale(0) : s.setScale(2, RoundingMode.HALF_UP)).toPlainString();
    }
}
