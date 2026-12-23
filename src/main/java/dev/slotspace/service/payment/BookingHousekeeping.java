package dev.slotspace.service.payment;

import dev.slotspace.config.SlotSpaceProperties;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.PaymentRepository;
import dev.slotspace.repository.RefundRepository;
import dev.slotspace.service.PlatformSettings;
import dev.slotspace.service.booking.BookingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Consumer;

/**
 * What time alone brings about: stays end, unpaid approvals lapse, and payments
 * or refunds whose news never arrived are looked up. Each item is handled by
 * itself, so one that fails does not stop the rest.
 */
@Component
public class BookingHousekeeping {

    private static final Logger log = LoggerFactory.getLogger(BookingHousekeeping.class);

    private final BookingRepository bookings;
    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final BookingService booking;
    private final PaymentService payment;
    private final PaymentMode mode;
    private final PlatformSettings settings;
    private final int standardWindow;

    public BookingHousekeeping(BookingRepository bookings, PaymentRepository payments, RefundRepository refunds,
                               BookingService booking, PaymentService payment, PaymentMode mode,
                               PlatformSettings settings, SlotSpaceProperties properties) {
        this.bookings = bookings;
        this.payments = payments;
        this.refunds = refunds;
        this.booking = booking;
        this.payment = payment;
        this.mode = mode;
        this.settings = settings;
        this.standardWindow = properties.getBooking().getPaymentWindowHours();
    }

    @Scheduled(fixedDelayString = "${slotspace.booking.housekeeping-ms:300000}",
            initialDelayString = "${slotspace.booking.housekeeping-ms:60000}")
    public void run() {
        each("complete booking", bookings.findDueForCompletion(LocalDate.now(ZoneId.of("Asia/Kolkata"))),
                booking::complete);
        if (!mode.isOn()) {
            return;   // nobody can pay, so nobody can be late
        }
        each("set the deadline of booking", bookings.findWithoutDeadline(), booking::setDeadline);
        each("check order", payments.findUnsettledOrders(
                Instant.now().minus(Math.max(settings.paymentWindowHours(), standardWindow) + 24L, ChronoUnit.HOURS), mode.isTest()), payment::check);
        each("expire booking", bookings.findLapsed(Instant.now()), this::lapse);
        each("send refund", refunds.findPending(mode.isTest()), payment::send);
    }

    /** Asks about the money one last time. If the provider cannot say, the booking is left for the next round. */
    private void lapse(Long bookingId) {
        payments.findOpenFor(bookingId).ifPresent(p -> payment.check(p.getProviderOrderId()));
        booking.expire(bookingId);
    }

    private static <T> void each(String what, List<T> items, Consumer<T> action) {
        for (T item : items) {
            try {
                action.accept(item);
            } catch (RuntimeException e) {
                log.warn("Could not {} {}; it will be tried again", what, item, e);
            }
        }
    }
}
