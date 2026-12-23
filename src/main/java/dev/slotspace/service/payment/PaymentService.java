package dev.slotspace.service.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.slotspace.config.SlotSpaceProperties;
import dev.slotspace.domain.Booking;
import dev.slotspace.domain.Payment;
import dev.slotspace.domain.Refund;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.domain.enums.PaymentStatus;
import dev.slotspace.domain.enums.RefundCause;
import dev.slotspace.domain.enums.RefundStatus;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.PaymentRepository;
import dev.slotspace.repository.RefundRepository;
import dev.slotspace.service.AuditService;
import dev.slotspace.service.NotificationService;
import dev.slotspace.service.booking.BookingService;
import dev.slotspace.support.Money;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Taking money and giving it back.
 *
 * <p>Three things can report a payment: the customer's browser, the provider's
 * webhook, and our own periodic check. All three end in {@link #settle}, which
 * locks the booking and does its work once, so their order and number do not
 * matter. The browser is only ever a hint: what it says must carry the
 * provider's signature, and the charge is then read from the provider itself.
 *
 * <p>No transaction is open while the provider is being called.
 */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);
    private static final Duration CLAIM = Duration.ofMinutes(10);

    /** What checkout needs in the browser. The key id is public; the secret never leaves the server. */
    public record Checkout(String keyId, String orderId, long amount, String currency, String description) {}

    public enum Outcome { CONFIRMED, WAITING, REFUNDING }

    /** @param problem why it cannot be paid now, or null when it can */
    public record PayPage(String reference, String warehouse, String zone, LocalDate from, LocalDate to,
                          BigDecimal amount, Instant payBy, String problem, String lastFailure) {}

    /** One charge and what came back from it, for the booking and payments pages. */
    public record Line(String reference, String warehouse, BigDecimal amount, Instant paidAt,
                       String providerId, boolean test, BigDecimal refunded, String refundNote) {}

    public record RefundCase(Long bookingId, String reference, String warehouse, String customer,
                             BigDecimal paid, BigDecimal refundable, boolean test, Instant cancelledAt, LocalDate starts,
                             String reason, boolean fullRefundDue) {}

    public record UnfinishedRefund(Long id, String reference, String customer, BigDecimal amount,
                                   boolean failed, boolean sent) {}

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final BookingRepository bookings;
    private final BookingService booking;
    private final PaymentGateway gateway;
    private final PaymentMode mode;
    private final SlotSpaceProperties.Payment.Razorpay settings;
    private final AuditService audit;
    private final NotificationService notifications;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    public PaymentService(PaymentRepository payments, RefundRepository refunds, BookingRepository bookings,
                          BookingService booking, PaymentGateway gateway, PaymentMode mode,
                          SlotSpaceProperties properties, AuditService audit,
                          NotificationService notifications, ObjectMapper json,
                          PlatformTransactionManager transactions) {
        this.payments = payments;
        this.refunds = refunds;
        this.bookings = bookings;
        this.booking = booking;
        this.gateway = gateway;
        this.mode = mode;
        this.settings = properties.getPayment().getRazorpay();
        this.audit = audit;
        this.notifications = notifications;
        this.json = json;
        this.tx = new TransactionTemplate(transactions);
    }

    // ==== paying ===============================================================

    @Transactional(readOnly = true)
    public PayPage page(String reference, Long customerId) {
        Booking b = mine(reference, customerId);
        return new PayPage(b.getReference(), b.getWarehouse().getName(),
                b.getZone().getCode() + " · " + b.getZone().getName(), b.getStartDate(), b.getEndDate(),
                b.getPriceTotal(), b.getPayBy(), problem(b),
                payments.findOpenFor(b.getId()).map(Payment::getFailureReason).orElse(null));
    }

    /**
     * Opens, or reopens, the one order for this booking. Reusing it is what makes
     * a second tab harmless: the provider accepts only one payment per order.
     */
    public Checkout start(String reference, Long customerId) {
        Optional<String> existing = tx.execute(s -> {
            Booking b = payable(reference, customerId);
            return payments.findOpenFor(b.getId()).filter(p -> usable(p, b)).map(Payment::getProviderOrderId);
        });
        if (existing.isPresent()) {
            // It may have been paid already in a tab that closed too soon.
            check(existing.get());
            return tx.execute(s -> checkout(payable(reference, customerId), existing.get()));
        }

        record Quote(BigDecimal amount, String currency) {}
        Quote quote = tx.execute(s -> {
            Booking b = payable(reference, customerId);
            return new Quote(b.getPriceTotal(), b.getCurrency());
        });
        String orderId = gateway.createOrder(Money.toMinorUnits(quote.amount()), quote.currency(), reference);

        return tx.execute(s -> {
            Booking b = payable(reference, customerId);
            Optional<Payment> open = payments.findOpenFor(b.getId());
            if (open.isPresent() && usable(open.get(), b)) {
                return checkout(b, open.get().getProviderOrderId());   // another tab was quicker
            }
            open.ifPresent(p -> {
                p.setStatus(PaymentStatus.CANCELLED);
                payments.saveAndFlush(p);
            });
            Payment p = new Payment();
            p.setBooking(b);
            p.setProviderOrderId(orderId);
            p.setAmount(quote.amount());
            p.setCurrency(quote.currency());
            p.setTestMode(mode.isTest());
            payments.save(p);
            if (b.getStatus() == BookingStatus.OWNER_APPROVED) {
                booking.moveToPayment(b.getId(), customerId);
            }
            return checkout(b, orderId);
        });
    }

    /** The browser says it was paid. Believed only as far as the provider's signature goes. */
    public Outcome finish(String reference, Long customerId, String orderId, String chargeId, String signature) {
        Long bookingId = tx.execute(s -> {
            Booking b = mine(reference, customerId);
            return payments.findBookingIdByOrder(orderId).filter(b.getId()::equals)
                    .orElseThrow(() -> new ValidationException("That payment does not belong to this booking."));
        });
        if (!gateway.signedCheckout(orderId, chargeId, signature)) {
            log.warn("Refused an unsigned payment claim for booking {}", reference);
            audit.record(customerId, "PAYMENT_CLAIM_REFUSED", "Booking", bookingId, null, null);
            throw new ValidationException("That payment could not be verified, so nothing was confirmed. "
                    + "If money did leave your account we will find it and update this booking.");
        }
        try {
            check(orderId);
        } catch (GatewayException e) {
            // Signed, so very likely paid; the webhook or the next check will settle it.
            log.warn("Could not read the charge for booking {} yet", reference, e);
        }
        return tx.execute(s -> switch (bookings.findById(bookingId).orElseThrow().getStatus()) {
            case CONFIRMED, COMPLETED -> Outcome.CONFIRMED;
            case OWNER_APPROVED, PAYMENT_PENDING -> Outcome.WAITING;
            default -> Outcome.REFUNDING;
        });
    }

    /** Asks the provider what became of an order, and acts on the answer. */
    public void check(String orderId) {
        List<PaymentGateway.Charge> charges = gateway.chargesFor(orderId);
        Optional<PaymentGateway.Charge> captured = charges.stream()
                .filter(PaymentGateway.Charge::captured).findFirst();
        if (captured.isEmpty()) {
            // Approved by the bank but not collected. Only collect it for a booking
            // that can still use it; otherwise the bank lets it go by itself.
            boolean wanted = Boolean.TRUE.equals(tx.execute(s -> payments.findBookingIdByOrder(orderId)
                    .flatMap(bookings::findById).filter(BookingService::isUnpaid).isPresent()));
            captured = charges.stream().filter(c -> wanted && c.authorized()).findFirst().map(this::collect)
                    .filter(PaymentGateway.Charge::captured);
        }
        captured.ifPresent(this::settle);
    }

    private PaymentGateway.Charge collect(PaymentGateway.Charge authorized) {
        try {
            return gateway.capture(authorized);
        } catch (GatewayException e) {
            return gateway.charge(authorized.id());   // someone else may have just collected it
        }
    }

    /**
     * Records a captured charge, once. A booking still waiting for it is
     * confirmed; one that closed in the meantime gets its money sent back.
     */
    void settle(PaymentGateway.Charge charge) {
        Long owed = tx.execute(s -> {
            Long bookingId = payments.findBookingIdByOrder(charge.orderId()).orElse(null);
            if (bookingId == null) {
                log.info("Ignored a charge for order {}, which is not ours", charge.orderId());
                return null;
            }
            Booking b = bookings.lockById(bookingId).orElseThrow();   // before the payment is read
            Payment p = payments.findByProviderOrderId(charge.orderId()).orElseThrow();
            if (p.getPaidAt() != null) {
                return null;
            }
            if (charge.amount() != Money.toMinorUnits(p.getAmount()) || !p.getCurrency().equals(charge.currency())) {
                String problem = "Charged " + charge.amount() + " " + charge.currency() + " in minor units, expected "
                        + Money.toMinorUnits(p.getAmount()) + " " + p.getCurrency();
                if (!problem.equals(p.getFailureReason())) {
                    p.setFailureReason(problem);
                    log.error("Booking {}: {}", b.getReference(), problem);
                    notifications.notifyAdmins(NotificationType.PAYMENT_FAILED, "A payment does not add up",
                            b.getReference() + ": " + problem + ". It was not confirmed.",
                            "/bookings/" + b.getReference());
                }
                return null;
            }
            p.setProviderPaymentId(charge.id());
            p.setStatus(PaymentStatus.PAID);
            p.setSignatureVerified(true);
            p.setPaidAt(Instant.now());
            p.setFailureReason(null);
            audit.recordWithin(null, "PAYMENT_RECEIVED", "Booking", bookingId,
                    Map.of("payment", charge.id(), "amount", p.getAmount(), "test", p.isTestMode()));

            if (b.getStatus() == BookingStatus.PAYMENT_PENDING) {
                booking.confirmAfterPayment(bookingId, null);
                return null;
            }
            notifications.notify(b.getCustomer(), NotificationType.REFUND_INITIATED, "Your payment is being returned",
                    b.getReference() + " had already closed when the payment arrived, so all of it is being refunded.",
                    "/bookings/" + b.getReference());
            return owe(p, p.getAmount(), RefundCause.LATE_PAYMENT, "The booking had already closed when the payment arrived").getId();
        });
        if (owed != null) {
            send(owed);
        }
    }

    // ==== webhook ================================================================

    /** @return false when the provider did not sign it, and it must be ignored entirely */
    public boolean webhook(byte[] body, String signature) {
        if (!gateway.signedWebhook(body, signature)) {
            return false;
        }
        JsonNode message;
        try {
            message = json.readTree(body);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        JsonNode charge = message.path("payload").path("payment").path("entity");
        JsonNode repayment = message.path("payload").path("refund").path("entity");
        switch (message.path("event").asText()) {
            case "payment.captured", "order.paid" -> {
                PaymentGateway.Charge c = RazorpayGateway.charge(charge);
                if (c.captured() && c.orderId() != null) {
                    settle(c);
                }
            }
            case "payment.authorized" -> {
                String order = charge.path("order_id").asText("");
                if (payments.findBookingIdByOrder(order).isPresent()) {
                    check(order);
                }
            }
            case "payment.failed" -> noteFailure(charge.path("order_id").asText(""),
                    charge.path("error_description").asText("The payment did not go through"));
            case "refund.processed", "refund.failed" -> reportRepayment(RazorpayGateway.repayment(repayment));
            default -> log.debug("Nothing to do for webhook {}", message.path("event").asText());
        }
        return true;
    }

    /** Kept so the customer sees why. The order stays open for another attempt. */
    private void noteFailure(String orderId, String why) {
        tx.executeWithoutResult(s -> payments.findBookingIdByOrder(orderId).ifPresent(id -> {
            bookings.lockById(id);
            payments.findByProviderOrderId(orderId).filter(p -> p.getPaidAt() == null)
                    .ifPresent(p -> p.setFailureReason(why.length() <= 300 ? why : why.substring(0, 300)));
        }));
    }

    private void reportRepayment(PaymentGateway.Repayment r) {
        boolean ours = Boolean.TRUE.equals(tx.execute(s -> r.refundId() != null && refunds.findById(r.refundId())
                .filter(x -> r.chargeId().equals(x.getPayment().getProviderPaymentId())).isPresent()));
        if (ours) {
            record(r.refundId(), r);
            return;
        }
        tx.executeWithoutResult(s -> payments.findByProviderPaymentId(r.chargeId()).ifPresent(p ->
                notifications.notifyAdmins(NotificationType.REFUND_COMPLETED, "A refund was made outside SlotSpace",
                        p.getBooking().getReference() + " had " + Money.format(BigDecimal.valueOf(r.amount(), 2))
                                + " refunded from the provider's dashboard. This booking does not reflect it.",
                        "/bookings/" + p.getBooking().getReference())));
    }

    // ==== giving money back ========================================================

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('ADMIN')")
    public List<RefundCase> refundCases() {
        return bookings.findAwaitingRefund().stream()
                .filter(b -> paid(b.getId())
                        .filter(p -> refunds.existsByPaymentIdAndCause(p.getId(), RefundCause.CANCELLATION)).isEmpty())
                .map(b -> new RefundCase(b.getId(), b.getReference(), b.getWarehouse().getName(),
                        b.getCustomer().getFullName(), paid(b.getId()).map(Payment::getAmount).orElse(BigDecimal.ZERO),
                        paid(b.getId()).map(this::refundable).orElse(BigDecimal.ZERO),
                        paid(b.getId()).map(Payment::isTestMode).orElse(true), b.getCancelledAt(), b.getStartDate(),
                        b.getCancellationReason(), b.isFullRefundDue()))
                .toList();
    }

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('ADMIN')")
    public List<UnfinishedRefund> unfinishedRefunds() {
        return refunds.findUnfinished().stream()
                .map(r -> new UnfinishedRefund(r.getId(), r.getPayment().getBooking().getReference(),
                        r.getPayment().getBooking().getCustomer().getFullName(), r.getAmount(),
                        r.getStatus() == RefundStatus.FAILED, r.getProviderRefundId() != null))
                .toList();
    }

    /**
     * An administrator's decision on a cancelled, paid booking. Where the terms
     * promise all of it back, nothing less is accepted here either.
     */
    @PreAuthorize("hasRole('ADMIN')")
    public void decideRefund(Long bookingId, BigDecimal amount, String note, Long adminId) {
        String said = note == null ? "" : note.trim();
        if (said.length() < 10 || said.length() > 400) {
            throw new ValidationException("Explain the decision in 10 to 400 characters. The customer will read it.");
        }
        Long owed = tx.execute(s -> {
            Booking b = bookings.lockById(bookingId)
                    .orElseThrow(() -> new NotFoundException("Booking", bookingId));
            Payment p = paid(bookingId).orElse(null);
            if (b.getStatus() != BookingStatus.REFUND_PENDING || p == null
                    || refunds.existsByPaymentIdAndCause(p.getId(), RefundCause.CANCELLATION)) {
                throw new ValidationException("This refund has already been decided.");
            }
            BigDecimal sum = amount == null ? BigDecimal.ZERO : amount;
            BigDecimal left = checkRefundable(p, sum);
            if (b.isFullRefundDue() && sum.compareTo(left) != 0) {
                throw new ValidationException("The published terms promise a full refund for this cancellation.");
            }
            audit.recordWithin(adminId, "REFUND_DECIDED", "Booking", bookingId, Map.of("amount", sum, "note", said));
            if (sum.signum() == 0) {
                booking.closeAfterRefund(bookingId, false, adminId, said);
                notifications.notify(b.getCustomer(), NotificationType.REFUND_DECLINED, "No refund for "
                        + b.getReference(), said, "/bookings/" + b.getReference());
                return null;
            }
            notifications.notify(b.getCustomer(), NotificationType.REFUND_INITIATED, "Refund approved",
                    rupees(sum) + " for " + b.getReference() + " is on its way. " + said,
                    "/bookings/" + b.getReference());
            return owe(p, sum, RefundCause.CANCELLATION, said).getId();
        });
        if (owed != null) {
            send(owed);
        }
    }

    @PreAuthorize("hasRole('ADMIN')")
    public void retryRefund(Long refundId, Long adminId) {
        tx.executeWithoutResult(s -> {
            Long bookingId = refunds.findBookingId(refundId)
                    .orElseThrow(() -> new NotFoundException("Refund", refundId));
            bookings.lockById(bookingId);
            Refund r = refunds.findById(refundId).orElseThrow();
            if (r.getStatus() == RefundStatus.PROCESSED) {
                throw new ValidationException("That refund has already gone through.");
            }
            if (r.getStatus() == RefundStatus.FAILED && r.getAmount().compareTo(refundable(r.getPayment())) > 0) {
                throw new ValidationException("Since it failed, this money has been returned another way.");
            }
            if (r.getStatus() == RefundStatus.FAILED) {
                r.setStatus(RefundStatus.PENDING);
                r.setProviderRefundId(null);
                r.setAttemptedAt(null);
            }
            audit.recordWithin(adminId, "REFUND_RETRIED", "Booking", bookingId, Map.of("refund", refundId));
        });
        send(refundId);
    }

    /** What an administrator could still return on this booking: nothing, if a cancellation is being settled. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('ADMIN')")
    public BigDecimal refundableFor(Long bookingId) {
        boolean elsewhere = bookings.findById(bookingId)
                .filter(b -> b.getStatus() == BookingStatus.REFUND_PENDING).isPresent();
        return elsewhere ? BigDecimal.ZERO : paid(bookingId).map(this::refundable).orElse(BigDecimal.ZERO);
    }

    /**
     * Money returned to settle a dispute. The booking itself carries on. Joins the
     * caller's transaction, which must hold the booking's lock; the caller then
     * passes the returned id to {@link #send} once that has committed.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    @PreAuthorize("hasRole('ADMIN')")
    public Long oweForDispute(Long bookingId, BigDecimal amount, String why) {
        if (bookings.findById(bookingId).orElseThrow().getStatus() == BookingStatus.REFUND_PENDING) {
            throw new ValidationException("This booking was cancelled. Decide its refund under Refunds first.");
        }
        Payment p = paid(bookingId).orElseThrow(() -> new ValidationException("Nothing was paid for this booking."));
        checkRefundable(p, amount);
        return owe(p, amount, RefundCause.DISPUTE, why).getId();
    }

    private BigDecimal refundable(Payment p) {
        return p.getAmount().subtract(refunds.committed(p.getId()));
    }

    private BigDecimal checkRefundable(Payment p, BigDecimal sum) {
        BigDecimal left = refundable(p);
        if (sum.signum() < 0 || sum.scale() > 2 || sum.compareTo(left) > 0) {
            throw new ValidationException("The refund must be between ₹0 and " + rupees(left)
                    + ", which is what has not been returned yet, in whole paise.");
        }
        if (sum.signum() > 0 && p.isTestMode() != mode.isTest()) {
            throw new ValidationException("This was paid in the other payment mode, so it cannot be refunded now.");
        }
        return left;
    }

    /** Written down before it is sent, so a crash in between leaves a debt on record, not a mystery. */
    private Refund owe(Payment p, BigDecimal amount, RefundCause cause, String why) {
        Refund r = new Refund();
        r.setPayment(p);
        r.setAmount(amount);
        r.setCause(cause);
        r.setReason(why);
        return refunds.saveAndFlush(r);
    }

    /**
     * Sends a refund, or finds out how an earlier attempt ended. Safe to call
     * again: one caller at a time holds the claim, and the provider is asked
     * whether it already has this refund before being asked to make it.
     */
    public void send(Long refundId) {
        record Debt(String chargeId, long amount) {}
        Debt debt = tx.execute(s -> {
            Instant now = Instant.now();
            if (refunds.claim(refundId, now, now.minus(CLAIM)) == 0) {
                return null;
            }
            Refund r = refunds.findById(refundId).orElseThrow();
            return new Debt(r.getPayment().getProviderPaymentId(), Money.toMinorUnits(r.getAmount()));
        });
        if (debt == null) {
            return;
        }
        try {
            PaymentGateway.Repayment made = gateway.repaymentsFor(debt.chargeId()).stream()
                    .filter(r -> refundId.equals(r.refundId()) && !"failed".equals(r.status())).findFirst()
                    .orElseGet(() -> gateway.refund(debt.chargeId(), debt.amount(), refundId));
            record(refundId, made);
        } catch (GatewayException e) {
            log.error("Refund {} was not completed", refundId, e);
            if (e.isRefused()) {
                record(refundId, new PaymentGateway.Repayment(null, debt.chargeId(), refundId, debt.amount(), "failed"));
            }   // otherwise unknown: left pending, and asked about again later
        }
    }

    private void record(Long refundId, PaymentGateway.Repayment made) {
        tx.executeWithoutResult(s -> {
            Booking b = bookings.lockById(refunds.findBookingId(refundId).orElseThrow()).orElseThrow();
            Refund r = refunds.findById(refundId).orElseThrow();
            if (r.getStatus() != RefundStatus.PENDING) {
                return;
            }
            if (made.id() != null) {
                r.setProviderRefundId(made.id());
            }
            if ("failed".equals(made.status())) {
                r.setStatus(RefundStatus.FAILED);
                notifications.notifyAdmins(NotificationType.REFUND_FAILED, "A refund failed",
                        rupees(r.getAmount()) + " for " + b.getReference() + " did not go through.", "/admin/refunds");
            } else if ("processed".equals(made.status())) {
                r.setStatus(RefundStatus.PROCESSED);
                r.setProcessedAt(Instant.now());
                Payment p = r.getPayment();
                refunds.flush();
                p.setStatus(refunds.returned(p.getId()).compareTo(p.getAmount()) >= 0
                        ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED);
                if (r.getCause() == RefundCause.CANCELLATION && b.getStatus() == BookingStatus.REFUND_PENDING) {
                    booking.closeAfterRefund(b.getId(), true, null, rupees(r.getAmount()) + " refunded");
                }
                notifications.notify(b.getCustomer(), NotificationType.REFUND_COMPLETED, "Refund sent",
                        rupees(r.getAmount()) + " for " + b.getReference()
                                + " has been sent back to the way you paid.", "/bookings/" + b.getReference());
            }
        });
    }

    // ==== showing =====================================================================

    /** For the booking's own customer or an administrator; the caller has checked which. */
    @Transactional(readOnly = true)
    public List<Line> linesFor(Long bookingId) {
        return payments.findByBookingIdOrderByCreatedAtDesc(bookingId).stream()
                .filter(p -> p.getPaidAt() != null).map(this::line).toList();
    }

    @Transactional(readOnly = true)
    public List<Line> paidBy(Long customerId) {
        return payments.findPaidBy(customerId, PageRequest.of(0, 100)).stream().map(this::line).toList();
    }

    private Line line(Payment p) {
        List<Refund> back = refunds.findByPaymentIdOrderByIdAsc(p.getId());
        BigDecimal done = back.stream().filter(r -> r.getStatus() == RefundStatus.PROCESSED)
                .map(Refund::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        // A failed refund is the administrators' to fix, so to the customer it is still coming.
        BigDecimal coming = back.stream().filter(r -> r.getStatus() != RefundStatus.PROCESSED)
                .map(Refund::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Line(p.getBooking().getReference(), p.getBooking().getWarehouse().getName(), p.getAmount(),
                p.getPaidAt(), p.getProviderPaymentId(), p.isTestMode(), done,
                coming.signum() > 0 ? rupees(coming) + " is on its way back" : null);
    }

    // ==== shared ==========================================================================

    /** Another customer is told it does not exist. An administrator cannot pay for someone either. */
    private Booking mine(String reference, Long customerId) {
        return bookings.findByReference(reference)
                .filter(b -> b.getCustomer().getId().equals(customerId))
                .orElseThrow(() -> new NotFoundException("Booking", reference));
    }

    private Booking payable(String reference, Long customerId) {
        Long id = bookings.findIdByReference(reference)
                .orElseThrow(() -> new NotFoundException("Booking", reference));
        bookings.lockById(id);
        Booking b = mine(reference, customerId);
        String problem = problem(b);
        if (problem != null) {
            throw new ValidationException(problem);
        }
        return b;
    }

    private String problem(Booking b) {
        if (b.getStatus() == BookingStatus.CONFIRMED || b.getStatus() == BookingStatus.COMPLETED) {
            return "This booking is already paid for.";
        }
        if (!BookingService.isUnpaid(b)) {
            return b.getStatus() == BookingStatus.REQUESTED
                    ? "The owner has not accepted this request yet." : "This booking is closed.";
        }
        if (!mode.isOn()) {
            return mode.notice();
        }
        if (b.getPayBy() != null && b.getPayBy().isBefore(Instant.now())) {
            return "The time to pay for this booking has passed.";
        }
        WarehouseStatus w = b.getWarehouse().getStatus();
        if (w == WarehouseStatus.SUSPENDED || w == WarehouseStatus.REJECTED) {
            return "This warehouse has been taken down, so please do not pay for it. You can cancel this booking.";
        }
        return null;
    }

    private boolean usable(Payment p, Booking b) {
        return p.isTestMode() == mode.isTest() && p.getProviderOrderId() != null
                && p.getAmount().compareTo(b.getPriceTotal()) == 0;
    }

    private Checkout checkout(Booking b, String orderId) {
        return new Checkout(settings.getKeyId(), orderId, Money.toMinorUnits(b.getPriceTotal()), b.getCurrency(),
                "Booking " + b.getReference());
    }

    private Optional<Payment> paid(Long bookingId) {
        return payments.findFirstByBookingIdAndPaidAtIsNotNullOrderByIdDesc(bookingId);
    }

    /** Exact, unlike {@link Money#format}: this is somebody's money. */
    static String rupees(BigDecimal amount) {
        return "₹" + new java.text.DecimalFormat("#,##0.00").format(amount);
    }
}
