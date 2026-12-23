package dev.slotspace.domain.enums;

import java.util.EnumSet;
import java.util.Set;

/**
 * Booking lifecycle. Transitions are enforced by {@code BookingStateMachine};
 * statuses in {@link #HOLDING_STATUSES} occupy the physical zone and are the
 * ones covered by the database exclusion constraint.
 */
public enum BookingStatus {
    REQUESTED,
    OWNER_APPROVED,
    PAYMENT_PENDING,
    CONFIRMED,
    COMPLETED,
    REJECTED,
    CANCELLED,
    REFUND_PENDING,
    REFUNDED,
    EXPIRED;

    public static final Set<BookingStatus> HOLDING_STATUSES =
            EnumSet.of(OWNER_APPROVED, PAYMENT_PENDING, CONFIRMED, COMPLETED);

    public static final Set<BookingStatus> ACTIVE_STATUSES =
            EnumSet.of(REQUESTED, OWNER_APPROVED, PAYMENT_PENDING, CONFIRMED);

    public static final Set<BookingStatus> TERMINAL_STATUSES =
            EnumSet.of(COMPLETED, REJECTED, CANCELLED, REFUNDED, EXPIRED);

    /** CSS modifier for the status pill. */
    public String tone() {
        return switch (this) {
            case CONFIRMED, COMPLETED -> "ok";
            case REQUESTED, OWNER_APPROVED, PAYMENT_PENDING, REFUND_PENDING -> "pending";
            case REFUNDED -> "info";
            case REJECTED, CANCELLED, EXPIRED -> "off";
        };
    }

    public String label() {
        return switch (this) {
            case REQUESTED       -> "Awaiting the owner";
            case OWNER_APPROVED  -> "Approved — payment next";
            case PAYMENT_PENDING -> "Payment pending";
            case CONFIRMED       -> "Confirmed";
            case COMPLETED       -> "Completed";
            case REJECTED        -> "Declined by the owner";
            case CANCELLED       -> "Cancelled";
            case REFUND_PENDING  -> "Refund under review";
            case REFUNDED        -> "Refunded";
            case EXPIRED         -> "Expired";
        };
    }

    public boolean holdsZone() {
        return HOLDING_STATUSES.contains(this);
    }

    public boolean isTerminal() {
        return TERMINAL_STATUSES.contains(this);
    }
}
