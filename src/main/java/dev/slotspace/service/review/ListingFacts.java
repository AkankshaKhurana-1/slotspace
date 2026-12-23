package dev.slotspace.service.review;

import dev.slotspace.domain.Facility;
import dev.slotspace.domain.GoodsCategory;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.support.Hashes;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * A fingerprint of everything a verified badge vouches for.
 *
 * <p>Used twice: to tell whether an owner's edit changed something that was
 * verified, and to make sure an administrator decides on the listing they
 * actually read. Prices, minimum stays, layout positions and whether a zone is
 * currently offered are the owner's to change freely and are left out.
 */
public final class ListingFacts {

    private ListingFacts() {
    }

    public static String of(Warehouse w, Collection<WarehouseZone> zones) {
        List<String> parts = Stream.concat(
                Stream.of(text(w.getName()), text(w.getDescription()), text(w.getWarehouseType()),
                        text(w.getAddressLine1()), text(w.getAddressLine2()), text(w.getLocality()),
                        text(w.getCity()), text(w.getState()), text(w.getPincode()),
                        number(w.getLatitude()), number(w.getLongitude()),
                        number(w.getTotalAreaSqft()), number(w.getUsableAreaSqft()),
                        codes(w.getFacilities().stream().map(Facility::getCode)),
                        codes(w.getSupportedGoods().stream().map(GoodsCategory::getCode))),
                zones.stream().sorted(Comparator.comparing(WarehouseZone::getCode)).map(ListingFacts::of))
                .toList();
        return Hashes.sha256(String.join("\u001e", parts));
    }

    /** The facts together with the evidence under them, for an administrator's decision. */
    public static String withFiles(String facts, Collection<Long> photoIds, Collection<Long> documentIds) {
        return Hashes.sha256(facts + "|" + photoIds.stream().sorted().toList()
                + "|" + documentIds.stream().sorted().toList());
    }

    public static String of(WarehouseZone z) {
        return String.join("\u001f", text(z.getCode()), text(z.getName()),
                number(z.getLengthFt()), number(z.getWidthFt()), number(z.getHeightFt()),
                number(z.getUsableAreaSqft()), text(z.getPalletCapacity()), text(z.getFloorLevel()),
                text(z.getAccessPath()), text(z.isTemperatureControlled()),
                text(z.isHumidityControlled()),
                codes(z.getAllowedGoods().stream().map(GoodsCategory::getCode)));
    }

    private static String codes(Stream<String> codes) {
        return String.join(",", codes.sorted().toList());
    }

    private static String text(Object v) {
        return v == null ? "" : v.toString().trim();
    }

    /** 40 and 40.00 are the same measurement. */
    private static String number(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString();
    }
}
