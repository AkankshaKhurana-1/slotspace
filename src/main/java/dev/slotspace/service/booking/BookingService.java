package dev.slotspace.service.booking;

import dev.slotspace.domain.Booking;
import dev.slotspace.domain.BookingStatusHistory;
import dev.slotspace.domain.User;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.repository.*;
import dev.slotspace.service.AuditService;
import dev.slotspace.service.NotificationService;
import dev.slotspace.service.PlatformSettings;
import dev.slotspace.service.allocation.AllocationRequest;
import dev.slotspace.service.allocation.SpaceAllocationEngine;
import dev.slotspace.service.allocation.ZoneAllocation;
import dev.slotspace.service.payment.PaymentMode;
import dev.slotspace.support.AccessDeniedDomainException;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.References;
import dev.slotspace.support.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The booking lifecycle. Every status change goes through
 * {@link BookingStateMachine}, and availability is proven again at each step
 * that starts or keeps a hold on a physical zone.
 */
@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    private final BookingRepository bookings;
    private final BookingStatusHistoryRepository history;
    private final WarehouseRepository warehouses;
    private final WarehouseZoneRepository zones;
    private final UserRepository users;
    private final SpaceAllocationEngine allocation;
    private final BookingStateMachine stateMachine;
    private final NotificationService notifications;
    private final AuditService audit;
    private final PlatformSettings settings;
    private final BookingViewAssembler viewAssembler;
    private final PaymentMode paymentMode;

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a 'IST'", Locale.ENGLISH).withZone(INDIA);

    public BookingService(BookingRepository bookings,
                          BookingStatusHistoryRepository history,
                          WarehouseRepository warehouses,
                          WarehouseZoneRepository zones,
                          UserRepository users,
                          SpaceAllocationEngine allocation,
                          BookingStateMachine stateMachine,
                          NotificationService notifications,
                          AuditService audit,
                          PlatformSettings settings,
                          BookingViewAssembler viewAssembler,
                          PaymentMode paymentMode) {
        this.bookings = bookings;
        this.history = history;
        this.warehouses = warehouses;
        this.zones = zones;
        this.users = users;
        this.allocation = allocation;
        this.stateMachine = stateMachine;
        this.notifications = notifications;
        this.audit = audit;
        this.viewAssembler = viewAssembler;
        this.settings = settings;
        this.paymentMode = paymentMode;
    }

    // ------------------------------------------------------------------
    // Creating a request
    // ------------------------------------------------------------------

    @Transactional
    public Booking request(Long customerId, Long zoneId, AllocationRequest request,
                           String goodsDescription) {
        validateDates(request.startDate(), request.endDate());

        WarehouseZone zone = zones.findById(zoneId)
                .orElseThrow(() -> new NotFoundException("Zone", zoneId));
        Warehouse warehouse = zone.getWarehouse();
        User customer = users.findById(customerId)
                .orElseThrow(() -> new NotFoundException("User", customerId));

        if (warehouse.getOwner().getId().equals(customerId)) {
            throw new ValidationException("You cannot book space in your own warehouse.");
        }

        if (!customer.isActive()) {
            throw new ValidationException("Your account cannot make bookings at the moment.");
        }
        if (!warehouse.getStatus().isPubliclyListable()) {
            throw new ValidationException("This warehouse is not taking bookings at the moment.");
        }

        // Physical feasibility, re-checked under a row lock.
        ZoneAllocation verdict = allocation.lockAndVerify(warehouse, zone, request);
        if (!verdict.feasible()) {
            throw new ValidationException(verdict.firstReason());
        }

        Booking booking = new Booking();
        booking.setReference(References.bookingReference());
        booking.setCustomer(customer);
        booking.setWarehouse(warehouse);
        booking.setZone(zone);
        booking.setStartDate(request.startDate());
        booking.setEndDate(request.endDate());
        booking.setAreaSqft(request.areaSqft());
        booking.setGoodsDescription(goodsDescription);
        booking.setStatus(BookingStatus.REQUESTED);
        booking.setPriceTotal(verdict.estimatedPrice());
        booking.setFreeCancelHours(settings.freeCancelHours());
        if (request.goodsCategoryId() != null) {
            zone.getAllowedGoods().stream()
                    .filter(g -> g.getId().equals(request.goodsCategoryId()))
                    .findFirst()
                    .ifPresent(booking::setGoodsCategory);
        }

        Booking saved = persist(booking, null, BookingStatus.REQUESTED, customerId,
                "Request created");

        notifications.notify(warehouse.getOwner(), NotificationType.BOOKING_REQUESTED,
                "New booking request",
                "%s asked for %s sq ft in %s from %s to %s."
                        .formatted(customer.getFullName(), request.areaSqft(),
                                zone.getName(), request.startDate(), request.endDate()),
                "/bookings/" + saved.getReference());

        audit.record(customerId, "BOOKING_REQUESTED", "Booking", saved.getId(),
                Map.of("zone", zone.getCode(), "warehouse", warehouse.getSlug()), null);
        return saved;
    }

    // ------------------------------------------------------------------
    // Owner decisions
    // ------------------------------------------------------------------

    @Transactional
    public Booking approve(Long bookingId, Long ownerId, String note) {
        Booking booking = loadForOwner(bookingId, ownerId);
        stateMachine.assertTransition(booking.getStatus(), BookingStatus.OWNER_APPROVED);

        if (!booking.getWarehouse().getStatus().isPubliclyListable()) {
            throw new ValidationException("This warehouse is not live, so its requests cannot be "
                    + "accepted until an administrator has reviewed it.");
        }

        if (!booking.getCustomer().isActive()) {
            throw new ValidationException("This customer's account is no longer active, so the request "
                    + "cannot be accepted. You can decline it.");
        }
        // Approval is the first status that holds the zone, so availability is
        // proven again here rather than trusted from request time.
        AllocationRequest request = toRequest(booking);
        ZoneAllocation verdict = allocation.lockAndVerify(
                booking.getWarehouse(), booking.getZone(), request);
        if (!verdict.feasible()) {
            throw new ValidationException(
                    "This zone can no longer take the booking: " + verdict.firstReason());
        }

        booking.setOwnerDecisionAt(Instant.now());
        booking.setOwnerDecisionNote(note);
        booking.setCommissionPercent(settings.commissionPercent());
        booking.setPayBy(paymentMode.isOn() ? deadline(booking) : null);
        Booking saved = transition(booking, BookingStatus.OWNER_APPROVED, ownerId, note);

        notifications.notify(booking.getCustomer(), NotificationType.BOOKING_APPROVED,
                "Booking approved",
                booking.getPayBy() == null
                        ? "The owner approved %s. Payments are switched off here, so it cannot be confirmed yet."
                                .formatted(booking.getReference())
                        : "The owner approved %s. Pay by %s to confirm the space."
                                .formatted(booking.getReference(), WHEN.format(booking.getPayBy())),
                "/bookings/" + booking.getReference());
        audit.record(ownerId, "BOOKING_APPROVED", "Booking", bookingId);
        return saved;
    }

    @Transactional
    public Booking reject(Long bookingId, Long ownerId, String reason) {
        Booking booking = loadForOwner(bookingId, ownerId);
        stateMachine.assertTransition(booking.getStatus(), BookingStatus.REJECTED);
        booking.setOwnerDecisionAt(Instant.now());
        booking.setOwnerDecisionNote(reason);
        Booking saved = transition(booking, BookingStatus.REJECTED, ownerId, reason);

        notifications.notify(booking.getCustomer(), NotificationType.BOOKING_REJECTED,
                "Booking not accepted",
                "The owner could not accept %s.%s".formatted(booking.getReference(),
                        reason == null || reason.isBlank() ? "" : " Reason: " + reason),
                "/bookings/" + booking.getReference());
        audit.record(ownerId, "BOOKING_REJECTED", "Booking", bookingId);
        return saved;
    }

    // ------------------------------------------------------------------
    // Payment steps
    // ------------------------------------------------------------------

    @Transactional
    public Booking moveToPayment(Long bookingId, Long customerId) {
        Booking booking = loadForCustomer(bookingId, customerId);
        stateMachine.assertTransition(booking.getStatus(), BookingStatus.PAYMENT_PENDING);
        return transition(booking, BookingStatus.PAYMENT_PENDING, customerId, "Payment started");
    }

    /**
     * Called only after the server verified the provider's signature.
     * Availability is proven one last time before the space is committed.
     */
    @Transactional
    public Booking confirmAfterPayment(Long bookingId, Long actorId) {
        Booking booking = lock(bookingId);
        stateMachine.assertTransition(booking.getStatus(), BookingStatus.CONFIRMED);

        ZoneAllocation verdict = allocation.lockAndVerify(
                booking.getWarehouse(), booking.getZone(), toRequest(booking));
        if (!verdict.feasible() && !onlyHeldByItself(booking)) {
            throw new ValidationException(
                    "The zone is no longer available: " + verdict.firstReason());
        }

        booking.setConfirmedAt(Instant.now());
        Booking saved = transition(booking, BookingStatus.CONFIRMED, actorId, "Payment verified");

        notifications.notify(booking.getCustomer(), NotificationType.BOOKING_CONFIRMED,
                "Booking confirmed",
                "%s is confirmed for %s to %s."
                        .formatted(booking.getReference(), booking.getStartDate(), booking.getEndDate()),
                "/bookings/" + booking.getReference());
        notifications.notify(booking.getWarehouse().getOwner(), NotificationType.BOOKING_CONFIRMED,
                "Booking confirmed",
                "%s is confirmed and the zone is now held."
                        .formatted(booking.getReference()),
                "/bookings/" + booking.getReference());
        audit.record(actorId, "BOOKING_CONFIRMED", "Booking", bookingId);
        return saved;
    }

    // ------------------------------------------------------------------
    // Cancellation and completion
    // ------------------------------------------------------------------

    @Transactional
    public Booking cancel(Long bookingId, Long actorId, String reason) {
        Booking booking = lock(bookingId);

        boolean isCustomer = booking.getCustomer().getId().equals(actorId);
        boolean isOwner = booking.getWarehouse().getOwner().getId().equals(actorId);
        if (!isCustomer && !isOwner && !isAdmin(actorId)) {
            throw new AccessDeniedDomainException("You cannot cancel this booking.");
        }
        if (!booking.isCancellable()) {
            throw new ValidationException("A %s booking cannot be cancelled."
                    .formatted(booking.getStatus().name().toLowerCase().replace('_', ' ')));
        }

        // A confirmed, paid booking goes to refund review rather than straight out.
        BookingStatus target = booking.getStatus() == BookingStatus.CONFIRMED
                ? BookingStatus.REFUND_PENDING
                : BookingStatus.CANCELLED;

        stateMachine.assertTransition(booking.getStatus(), target);
        booking.setCancelledAt(Instant.now());
        booking.setCancellationReason(reason);
        // The terms: inside the window, or when it was not the customer's doing, all of it.
        booking.setFullRefundDue(target == BookingStatus.REFUND_PENDING
                && (!isCustomer || isWithinFreeCancellation(booking)));
        Booking saved = transition(booking, target, actorId, reason);

        // Whoever did not do it hears about it: both sides, when it was an administrator.
        if (!isCustomer) {
            tellCancelled(booking, booking.getCustomer(), reason);
        }
        if (!isOwner) {
            tellCancelled(booking, booking.getWarehouse().getOwner(), reason);
        }
        audit.record(actorId, "BOOKING_CANCELLED", "Booking", bookingId,
                Map.of("target", target.name()), null);
        if (target == BookingStatus.REFUND_PENDING) {
            notifications.notifyAdmins(NotificationType.BOOKING_CANCELLED, "A refund needs a decision",
                    booking.getReference() + " was paid for and has been cancelled.", "/admin/refunds");
        }
        return saved;
    }

    private void tellCancelled(Booking booking, User who, String reason) {
        notifications.notify(who, NotificationType.BOOKING_CANCELLED, "Booking cancelled",
                "%s was cancelled.%s".formatted(booking.getReference(),
                        reason == null || reason.isBlank() ? "" : " Reason: " + reason),
                "/bookings/" + booking.getReference());
    }

    /**
     * Closes a request nobody has paid for, when one of its accounts is suspended.
     *
     * @return false when it was paid for or closed in the meantime, and so left alone
     */
    @Transactional
    public boolean withdrawUnpaid(Long bookingId, Long adminId, String why) {
        Booking booking = lock(bookingId);
        if (booking.getStatus() != BookingStatus.REQUESTED && !isUnpaid(booking)) {
            return false;
        }
        booking.setCancelledAt(Instant.now());
        booking.setCancellationReason(why);
        transition(booking, BookingStatus.CANCELLED, adminId, why);
        tellCancelled(booking, booking.getCustomer(), why);
        tellCancelled(booking, booking.getWarehouse().getOwner(), why);
        audit.recordWithin(adminId, "BOOKING_CANCELLED", "Booking", bookingId, Map.of("note", why));
        return true;
    }

    /** Free cancellation window, measured from now to the start of the stay. */
    public boolean isWithinFreeCancellation(Booking booking) {
        long hours = java.time.Duration.between(Instant.now(),
                booking.getStartDate().atStartOfDay(INDIA).toInstant()).toHours();
        return hours >= (booking.getFreeCancelHours() == null ? settings.freeCancelHours()
                : booking.getFreeCancelHours());
    }

    /** Marks a stay finished, if it still is by the time the row is locked. */
    @Transactional
    public void complete(Long bookingId) {
        Booking booking = lock(bookingId);
        if (booking.getStatus() != BookingStatus.CONFIRMED || !booking.getEndDate().isBefore(LocalDate.now(INDIA))) {
            return;
        }
        booking.setCompletedAt(Instant.now());
        transition(booking, BookingStatus.COMPLETED, null, "Stay finished");
        notifications.notify(booking.getCustomer(), NotificationType.BOOKING_COMPLETED,
                "Stay complete", booking.getReference() + " has ended. How was it? Your review helps other customers.",
                "/bookings/" + booking.getReference() + "/review");
    }

    /** Lets go of a zone nobody paid for. */
    @Transactional
    public void expire(Long bookingId) {
        Booking booking = lock(bookingId);
        if (!isUnpaid(booking) || booking.getPayBy() == null || booking.getPayBy().isAfter(Instant.now())) {
            return;
        }
        transition(booking, BookingStatus.EXPIRED, null, "Not paid in time");
        for (User u : List.of(booking.getCustomer(), booking.getWarehouse().getOwner())) {
            notifications.notify(u, NotificationType.BOOKING_EXPIRED, "Booking lapsed",
                    booking.getReference() + " was not paid for in time, so the zone is free again.",
                    "/bookings/" + booking.getReference());
        }
    }

    /** Gives a deadline to a booking approved while payments were still switched off. */
    @Transactional
    public void setDeadline(Long bookingId) {
        Booking booking = lock(bookingId);
        if (!isUnpaid(booking) || booking.getPayBy() != null) {
            return;
        }
        booking.setPayBy(deadline(booking));
        notifications.notify(booking.getCustomer(), NotificationType.PAYMENT_PENDING, "You can pay now",
                "Pay for %s by %s to confirm the space."
                        .formatted(booking.getReference(), WHEN.format(booking.getPayBy())),
                "/payments/" + booking.getReference());
    }

    /** Closes a cancelled, paid booking once its refund is settled one way or the other. */
    @Transactional
    public void closeAfterRefund(Long bookingId, boolean refunded, Long actorId, String note) {
        transition(lock(bookingId), refunded ? BookingStatus.REFUNDED : BookingStatus.CANCELLED, actorId, note);
    }

    public static boolean isUnpaid(Booking b) {
        return b.getStatus() == BookingStatus.OWNER_APPROVED || b.getStatus() == BookingStatus.PAYMENT_PENDING;
    }

    /** The payment window, but never past the first day of the stay. */
    private Instant deadline(Booking b) {
        Instant window = Instant.now().plus(settings.paymentWindowHours(), ChronoUnit.HOURS);
        Instant dayAfterStart = b.getStartDate().plusDays(1).atStartOfDay(INDIA).toInstant();
        return window.isBefore(dayAfterStart) ? window : dayAfterStart;
    }

    private Booking lock(Long bookingId) {
        return bookings.lockById(bookingId).orElseThrow(() -> new NotFoundException("Booking", bookingId));
    }

    // ------------------------------------------------------------------
    // Reads
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public Booking get(Long bookingId, Long actorId) {
        Booking booking = bookings.findById(bookingId)
                .orElseThrow(() -> new NotFoundException("Booking", bookingId));
        boolean permitted = booking.getCustomer().getId().equals(actorId)
                || booking.getWarehouse().getOwner().getId().equals(actorId)
                || isAdmin(actorId);
        if (!permitted) {
            throw new AccessDeniedDomainException("You cannot view this booking.");
        }
        return booking;
    }

    /** Booking, history and cancellation window, read in one transaction. */
    public record BookingDetail(dev.slotspace.dto.response.BookingCardView booking,
                                List<BookingStatusHistory> timeline,
                                boolean freeCancellation, Instant payBy, BigDecimal commissionPercent) {}

    @Transactional(readOnly = true)
    public BookingDetail detailFor(String reference, Long actorId,
                                   dev.slotspace.domain.enums.Role role) {
        Booking b = getByReference(reference, actorId);
        BookingViewAssembler.Detail d = viewAssembler.detail(b, actorId, role);
        return new BookingDetail(d.booking(), d.timeline(), isWithinFreeCancellation(b), b.getPayBy(),
                b.getStatus() == BookingStatus.REQUESTED ? settings.commissionPercent() : b.getCommissionPercent());
    }

    /** The zone and its warehouse, flattened for the request form. */
    @Transactional(readOnly = true)
    public dev.slotspace.dto.response.ZoneBookingView zoneForBooking(Long zoneId) {
        WarehouseZone z = zones.findById(zoneId)
                .orElseThrow(() -> new NotFoundException("Zone", zoneId));
        Warehouse w = z.getWarehouse();
        if (!w.getStatus().isPubliclyListable()) {
            throw new NotFoundException("Zone", zoneId);
        }
        return new dev.slotspace.dto.response.ZoneBookingView(
                z.getId(), z.getCode(), z.getName(), z.getUsableAreaSqft(), z.getHeightFt(),
                z.getPalletCapacity(), z.getAccessPath().name(), z.getPricePerSqftMonth(),
                z.getMinBookingDays(), w.getId(), w.getName(), w.getSlug(), w.getCity());
    }

    /** A quote by zone id, so a caller need not hold the entity. */
    @Transactional(readOnly = true)
    public BigDecimal quote(Long zoneId, BigDecimal area, LocalDate start, LocalDate end) {
        WarehouseZone z = zones.findById(zoneId)
                .orElseThrow(() -> new NotFoundException("Zone", zoneId));
        return quote(z, area, start, end);
    }

    /** Same access rules as {@link #get}, but addressed by the public reference. */
    @Transactional(readOnly = true)
    public Booking getByReference(String reference, Long actorId) {
        Booking booking = bookings.findByReference(reference)
                .orElseThrow(() -> new NotFoundException("Booking", reference));
        boolean permitted = booking.getCustomer().getId().equals(actorId)
                || booking.getWarehouse().getOwner().getId().equals(actorId)
                || isAdmin(actorId);
        if (!permitted) {
            throw new AccessDeniedDomainException("You cannot view this booking.");
        }
        return booking;
    }

    @Transactional(readOnly = true)
    public Page<Booking> forCustomer(Long customerId, Pageable pageable) {
        return bookings.findByCustomerIdOrderByCreatedAtDesc(customerId, pageable);
    }

    @Transactional(readOnly = true)
    public Page<Booking> forOwner(Long ownerId, Pageable pageable) {
        return bookings.findByWarehouseOwnerIdOrderByCreatedAtDesc(ownerId, pageable);
    }

    @Transactional(readOnly = true)
    public List<BookingStatusHistory> timeline(Long bookingId) {
        return history.findByBookingIdOrderByCreatedAtAsc(bookingId);
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    private Booking transition(Booking booking, BookingStatus to, Long actorId, String note) {
        BookingStatus from = booking.getStatus();
        stateMachine.assertTransition(from, to);
        booking.setStatus(to);
        return persist(booking, from, to, actorId, note);
    }

    private Booking persist(Booking booking, BookingStatus from, BookingStatus to,
                            Long actorId, String note) {
        Booking saved;
        try {
            saved = bookings.saveAndFlush(booking);
        } catch (DataIntegrityViolationException e) {
            // The exclusion constraint fired: another request won the zone first.
            if (String.valueOf(e.getMostSpecificCause().getMessage()).contains("excl_zone_overlap")) {
                throw new ValidationException(
                        "Another booking took this zone for those dates a moment ago. "
                        + "Please choose different dates or another zone.");
            }
            throw e;
        }
        BookingStatusHistory entry = new BookingStatusHistory();
        entry.setBooking(saved);
        entry.setFromStatus(from);
        entry.setToStatus(to);
        entry.setNote(note);
        if (actorId != null) {
            users.findById(actorId).ifPresent(entry::setActor);
        }
        history.save(entry);
        return saved;
    }

    private boolean onlyHeldByItself(Booking booking) {
        List<Booking> conflicts = bookings.findConflictingForZones(
                List.of(booking.getZone().getId()), booking.getStartDate(), booking.getEndDate(),
                BookingStatus.HOLDING_STATUSES);
        return conflicts.stream().allMatch(b -> b.getId().equals(booking.getId()));
    }

    private AllocationRequest toRequest(Booking booking) {
        return new AllocationRequest(
                booking.getAreaSqft(),
                booking.getStartDate(),
                booking.getEndDate(),
                booking.getGoodsCategory() == null ? null : booking.getGoodsCategory().getId(),
                null,
                Set.of(),
                false,
                null);
    }

    private Booking loadForOwner(Long bookingId, Long ownerId) {
        Booking booking = lock(bookingId);
        if (!booking.getWarehouse().getOwner().getId().equals(ownerId) && !isAdmin(ownerId)) {
            throw new AccessDeniedDomainException("This booking belongs to another owner.");
        }
        return booking;
    }

    private Booking loadForCustomer(Long bookingId, Long customerId) {
        Booking booking = lock(bookingId);
        if (!booking.getCustomer().getId().equals(customerId) && !isAdmin(customerId)) {
            throw new AccessDeniedDomainException("This booking belongs to another customer.");
        }
        return booking;
    }

    private boolean isAdmin(Long userId) {
        return userId != null && users.findById(userId)
                .map(u -> u.getRole() == dev.slotspace.domain.enums.Role.ADMIN)
                .orElse(false);
    }

    private void validateDates(LocalDate start, LocalDate end) {
        if (start == null || end == null) {
            throw new ValidationException("Both a start and an end date are needed.");
        }
        if (end.isBefore(start)) {
            throw new ValidationException("The end date cannot be before the start date.");
        }
        if (start.isBefore(LocalDate.now())) {
            throw new ValidationException("The start date cannot be in the past.");
        }
        long days = java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1;
        int most = settings.maxBookingDays();
        if (days > most) {
            throw new ValidationException("A booking cannot run longer than %d days."
                    .formatted(most));
        }
    }

    public BigDecimal quote(WarehouseZone zone, BigDecimal area, LocalDate start, LocalDate end) {
        long days = java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1;
        return allocation.price(zone, area, days);
    }
}
