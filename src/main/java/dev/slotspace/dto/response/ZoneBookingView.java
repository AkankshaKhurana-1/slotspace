package dev.slotspace.dto.response;

import java.math.BigDecimal;

/** The zone and its warehouse, flattened for the booking request form. */
public record ZoneBookingView(
        Long zoneId,
        String zoneCode,
        String zoneName,
        BigDecimal usableAreaSqft,
        BigDecimal heightFt,
        Integer palletCapacity,
        String accessPath,
        BigDecimal pricePerSqftMonth,
        int minBookingDays,
        Long warehouseId,
        String warehouseName,
        String warehouseSlug,
        String warehouseCity
) {}
