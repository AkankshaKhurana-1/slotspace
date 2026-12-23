package dev.slotspace.domain.enums;

/** Why money goes back. Only a cancellation's refund closes the booking. */
public enum RefundCause { CANCELLATION, LATE_PAYMENT, DISPUTE }
