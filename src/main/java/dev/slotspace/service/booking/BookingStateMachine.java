package dev.slotspace.service.booking;

import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.support.ValidationException;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The only place a booking's status may change shape.
 *
 * <pre>
 * REQUESTED ──approve──▶ OWNER_APPROVED ──start payment──▶ PAYMENT_PENDING
 *     │                        │                                  │
 *     │                        │                                  ├─paid──▶ CONFIRMED ──▶ COMPLETED
 *     ├─reject──▶ REJECTED     ├─cancel──▶ CANCELLED              └─fail/expire──▶ CANCELLED / EXPIRED
 *     └─cancel──▶ CANCELLED    └─expire──▶ EXPIRED
 *
 * CONFIRMED ──cancel──▶ REFUND_PENDING ──refund──▶ REFUNDED
 *                             └─no refund due──▶ CANCELLED
 * </pre>
 */
@Component
public class BookingStateMachine {

    private static final Map<BookingStatus, Set<BookingStatus>> ALLOWED =
            new EnumMap<>(BookingStatus.class);

    static {
        ALLOWED.put(BookingStatus.REQUESTED, EnumSet.of(
                BookingStatus.OWNER_APPROVED, BookingStatus.REJECTED,
                BookingStatus.CANCELLED, BookingStatus.EXPIRED));

        ALLOWED.put(BookingStatus.OWNER_APPROVED, EnumSet.of(
                BookingStatus.PAYMENT_PENDING, BookingStatus.CANCELLED,
                BookingStatus.EXPIRED));

        ALLOWED.put(BookingStatus.PAYMENT_PENDING, EnumSet.of(
                BookingStatus.CONFIRMED, BookingStatus.CANCELLED,
                BookingStatus.EXPIRED, BookingStatus.OWNER_APPROVED));

        ALLOWED.put(BookingStatus.CONFIRMED, EnumSet.of(
                BookingStatus.COMPLETED, BookingStatus.REFUND_PENDING,
                BookingStatus.CANCELLED));

        ALLOWED.put(BookingStatus.REFUND_PENDING, EnumSet.of(
                BookingStatus.REFUNDED, BookingStatus.CANCELLED));

        ALLOWED.put(BookingStatus.COMPLETED, EnumSet.noneOf(BookingStatus.class));
        ALLOWED.put(BookingStatus.REJECTED, EnumSet.noneOf(BookingStatus.class));
        ALLOWED.put(BookingStatus.CANCELLED, EnumSet.noneOf(BookingStatus.class));
        ALLOWED.put(BookingStatus.REFUNDED, EnumSet.noneOf(BookingStatus.class));
        ALLOWED.put(BookingStatus.EXPIRED, EnumSet.noneOf(BookingStatus.class));
    }

    public boolean canTransition(BookingStatus from, BookingStatus to) {
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }

    public Set<BookingStatus> nextStates(BookingStatus from) {
        return ALLOWED.getOrDefault(from, Set.of());
    }

    public void assertTransition(BookingStatus from, BookingStatus to) {
        if (!canTransition(from, to)) {
            throw new ValidationException(
                    "A booking cannot move from " + from + " to " + to + ".");
        }
    }
}
