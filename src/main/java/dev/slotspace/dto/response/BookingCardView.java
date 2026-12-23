package dev.slotspace.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** A booking as the lists and detail pages show it. */
public record BookingCardView(
        Long id,
        String reference,
        String status,
        String statusLabel,
        String warehouseName,
        String warehouseSlug,
        String warehouseCity,
        String zoneCode,
        String zoneName,
        LocalDate startDate,
        LocalDate endDate,
        BigDecimal areaSqft,
        String goodsCategory,
        String goodsDescription,
        BigDecimal priceTotal,
        String currency,
        String customerName,
        String customerEmail,
        String ownerDecisionNote,
        String cancellationReason,
        boolean canApprove,
        boolean canReject,
        boolean canPay,
        boolean canCancel,
        boolean canReview
) {

    public long days() {
        return ChronoUnit.DAYS.between(startDate, endDate) + 1;
    }

    public boolean active() {
        return switch (status) {
            case "REQUESTED", "OWNER_APPROVED", "PAYMENT_PENDING", "CONFIRMED" -> true;
            default -> false;
        };
    }

    public boolean finished() {
        return "COMPLETED".equals(status);
    }

    /** CSS modifier for the status pill. */
    public String tone() {
        return switch (status) {
            case "CONFIRMED", "COMPLETED" -> "ok";
            case "REQUESTED", "OWNER_APPROVED", "PAYMENT_PENDING", "REFUND_PENDING" -> "pending";
            case "REJECTED", "CANCELLED", "EXPIRED" -> "off";
            case "REFUNDED" -> "info";
            default -> "off";
        };
    }
}
