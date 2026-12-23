package dev.slotspace.service.booking;

import dev.slotspace.domain.enums.BookingStatus;

import java.util.List;

/** Booking statuses as people look for them. Every status is in exactly one. */
public enum BookingGroup {
    REQUESTED("Waiting for an answer", BookingStatus.REQUESTED),
    UNPAID("Waiting for payment", BookingStatus.OWNER_APPROVED, BookingStatus.PAYMENT_PENDING),
    CONFIRMED("Confirmed", BookingStatus.CONFIRMED),
    COMPLETED("Finished", BookingStatus.COMPLETED),
    CLOSED("Declined or cancelled", BookingStatus.REJECTED, BookingStatus.CANCELLED, BookingStatus.EXPIRED,
            BookingStatus.REFUND_PENDING, BookingStatus.REFUNDED);

    private final String label;
    private final List<BookingStatus> statuses;

    BookingGroup(String label, BookingStatus... statuses) {
        this.label = label;
        this.statuses = List.of(statuses);
    }

    public String label() {
        return label;
    }

    public List<BookingStatus> statuses() {
        return statuses;
    }
}
