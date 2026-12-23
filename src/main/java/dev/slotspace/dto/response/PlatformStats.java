package dev.slotspace.dto.response;

import java.math.BigDecimal;

/** Headline counts shown on the landing page. Always read from the database. */
public record PlatformStats(
        long verifiedWarehouses,
        long bookableZones,
        BigDecimal listedAreaSqft,
        long cities,
        long completedBookings
) {
    public static PlatformStats empty() {
        return new PlatformStats(0, 0, BigDecimal.ZERO, 0, 0);
    }
}
