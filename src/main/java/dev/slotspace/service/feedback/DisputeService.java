package dev.slotspace.service.feedback;

import dev.slotspace.domain.Booking;
import dev.slotspace.domain.Dispute;
import dev.slotspace.domain.DisputeMessage;
import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.DisputeStatus;
import dev.slotspace.domain.enums.DisputeType;
import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.DisputeMessageRepository;
import dev.slotspace.repository.DisputeRepository;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.security.AppUser;
import dev.slotspace.service.AuditService;
import dev.slotspace.service.NotificationService;
import dev.slotspace.service.media.FileKind;
import dev.slotspace.service.media.WarehouseFileService;
import dev.slotspace.service.payment.PaymentService;
import dev.slotspace.service.storage.FileStore;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;


/**
 * Problems between a customer and an owner, settled by a person.
 *
 * <p>Both sides see everything the other says, so neither is judged on something
 * they had no chance to answer. Administrators can keep notes of their own.
 * Every change locks the booking, which is also what refunds lock.
 */
@Service
public class DisputeService {

    private static final Logger log = LoggerFactory.getLogger(DisputeService.class);

    /** Published in the terms. */
    public static final int DAYS_AFTER_STAY = 30;
    private static final int MAX_MESSAGES = 200;

    public record Row(Long id, String reference, String warehouse, String type, String status, String tone,
                      Instant openedAt, String raisedBy) {}

    public record Tab(String status, String label, long count, boolean active) {}

    public record Queue(List<Row> rows, List<Tab> tabs, int page, int pageCount) {}

    /** @param who which side is speaking, in words; @param mine whether it was the viewer */
    public record Said(Long id, String who, boolean mine, boolean internal, String body, String file, Instant at) {}

    public record Case(Long id, String reference, String warehouse, String slug, String type, String status,
                       String tone, boolean live, String raisedBy, Instant openedAt, String customer, String owner,
                       List<Said> messages, String resolution, BigDecimal refund, Instant closedAt,
                       boolean canWithdraw, boolean staff, boolean canTake, BigDecimal refundable) {}

    public record Subject(String reference, String warehouse, LocalDate until) {}

    private final DisputeRepository disputes;
    private final DisputeMessageRepository messages;
    private final BookingRepository bookings;
    private final UserRepository users;
    private final PaymentService payments;
    private final FileStore store;
    private final NotificationService notifications;
    private final AuditService audit;
    private final TransactionTemplate tx;

    public DisputeService(DisputeRepository disputes, DisputeMessageRepository messages, BookingRepository bookings,
                          UserRepository users, PaymentService payments, FileStore store,
                          NotificationService notifications, AuditService audit,
                          PlatformTransactionManager transactions) {
        this.disputes = disputes;
        this.messages = messages;
        this.bookings = bookings;
        this.users = users;
        this.payments = payments;
        this.store = store;
        this.notifications = notifications;
        this.audit = audit;
        this.tx = new TransactionTemplate(transactions);
    }

    // ==== the two sides =============================================================

    @Transactional(readOnly = true)
    public Subject subject(String reference, Long userId) {
        Booking b = raisable(bookings.findByReference(reference).orElse(null), reference, userId);
        return new Subject(b.getReference(), b.getWarehouse().getName(), b.getEndDate().plusDays(DAYS_AFTER_STAY));
    }

    public Long open(String reference, Long userId, DisputeType type, String description,
                     WarehouseFileService.Upload file) {
        String said = ReviewService.text(description, 20, 4000, "Your description");
        return withFile(file, stored -> tx.execute(s -> {
            Booking b = raisable(bookings.findIdByReference(reference).flatMap(bookings::lockById).orElse(null),
                    reference, userId);
            Dispute d = new Dispute();
            d.setBooking(b);
            d.setRaisedBy(users.getReferenceById(userId));
            d.setDisputeType(type);
            d.setDescription(said);
            disputes.save(d);
            say(d, userId, said, false, stored);
            audit.recordWithin(userId, "DISPUTE_OPENED", "Booking", b.getId(), Map.of("type", type.name()));

            User other = isCustomer(b, userId) ? b.getWarehouse().getOwner() : b.getCustomer();
            notifications.notify(other, NotificationType.DISPUTE_OPENED, "A problem was reported",
                    b.getReference() + ": " + type.label() + ". Please give your side.", link(d));
            notifications.notifyAdmins(NotificationType.DISPUTE_OPENED, "A dispute was opened",
                    b.getReference() + ": " + type.label() + ".", link(d));
            return d.getId();
        }));
    }

    /** @param internal an administrator's own note; ignored, as a safeguard, from anyone else */
    public void reply(Long disputeId, AppUser me, String body, boolean internal, WarehouseFileService.Upload file) {
        String said = ReviewService.text(body, 2, 4000, "Your message");
        boolean secret = internal && me.isAdmin();
        withFile(file, stored -> tx.execute(s -> {
            Dispute d = locked(disputeId, me);
            if (!d.getStatus().isLive()) {
                throw new ValidationException("This dispute is closed.");
            }
            if (messages.countByDisputeId(disputeId) >= MAX_MESSAGES) {
                throw new ValidationException("This conversation is full. An administrator will decide on what is here.");
            }
            say(d, me.getId(), said, secret, stored);
            if (!secret) {
                tellOthers(d, me.getId(), "New message about " + d.getBooking().getReference(), said);
            }
            return null;
        }));
    }

    /** Only by whoever raised it: the other side cannot make a complaint go away. */
    @Transactional
    public void withdraw(Long disputeId, AppUser me) {
        Dispute d = locked(disputeId, me);
        if (!d.getRaisedBy().getId().equals(me.getId()) || !d.getStatus().isLive()) {
            throw new ValidationException("This dispute cannot be withdrawn.");
        }
        d.setStatus(DisputeStatus.WITHDRAWN);
        d.setResolvedAt(Instant.now());
        audit.recordWithin(me.getId(), "DISPUTE_WITHDRAWN", "Booking", d.getBooking().getId(), Map.of());
        tellOthers(d, me.getId(), "Dispute withdrawn", d.getBooking().getReference() + ": it was withdrawn.");
    }

    @Transactional(readOnly = true)
    public List<Row> involving(Long userId) {
        return disputes.findInvolving(userId, PageRequest.of(0, 100)).stream().map(this::row).toList();
    }

    @Transactional(readOnly = true)
    public List<Row> forBooking(Long bookingId) {
        return disputes.findByBookingIdOrderByIdDesc(bookingId).stream().map(this::row).toList();
    }

    /** Whether the page should offer to raise one. */
    @Transactional(readOnly = true)
    public boolean canOpen(Long bookingId, Long userId) {
        try {
            raisable(bookings.findById(bookingId).orElse(null), "", userId);
            return true;
        } catch (ValidationException | NotFoundException e) {
            return false;
        }
    }

    @Transactional(readOnly = true)
    public Case view(Long disputeId, AppUser me) {
        Dispute d = visible(disputeId, me);
        Booking b = d.getBooking();
        boolean live = d.getStatus().isLive();
        return new Case(d.getId(), b.getReference(), b.getWarehouse().getName(), b.getWarehouse().getSlug(),
                d.getDisputeType().label(), d.getStatus().label(), d.getStatus().tone(), live,
                side(b, d.getRaisedBy()), d.getCreatedAt(),
                me.isAdmin() ? b.getCustomer().getFullName() + ", " + b.getCustomer().getEmail() : null,
                me.isAdmin() ? b.getWarehouse().getOwner().getFullName() + ", "
                        + b.getWarehouse().getOwner().getEmail() : null,
                messages.findFor(disputeId).stream()
                        .filter(m -> me.isAdmin() || !m.isInternal())
                        .map(m -> new Said(m.getId(), side(b, m.getAuthor()), m.getAuthor().getId().equals(me.getId()),
                                m.isInternal(), m.getBody(), m.getAttachmentName(), m.getCreatedAt()))
                        .toList(),
                d.getResolution(), d.getRefundAmount(), d.getResolvedAt(),
                live && d.getRaisedBy().getId().equals(me.getId()), me.isAdmin(),
                me.isAdmin() && d.getStatus() == DisputeStatus.OPEN,
                me.isAdmin() && live ? payments.refundableFor(b.getId()) : BigDecimal.ZERO);
    }

    @Transactional(readOnly = true)
    public WarehouseFileService.Download file(Long disputeId, Long messageId, AppUser me) {
        visible(disputeId, me);
        DisputeMessage m = messages.findById(messageId)
                .filter(x -> x.getDispute().getId().equals(disputeId) && x.getAttachmentKey() != null)
                .filter(x -> me.isAdmin() || !x.isInternal())
                .orElseThrow(() -> new NotFoundException("File", messageId));
        try {
            return new WarehouseFileService.Download(m.getAttachmentName(), m.getAttachmentType(), false,
                    store.open(m.getAttachmentKey()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ==== administrators ================================================================

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('ADMIN')")
    public Queue queue(DisputeStatus status, int page) {
        Page<Dispute> found = disputes.findByStatusOrderById(status, PageRequest.of(Math.max(0, page), 25));
        return new Queue(found.map(this::row).getContent(),
                java.util.Arrays.stream(DisputeStatus.values())
                        .map(s -> new Tab(s.name(), s.label(), disputes.countByStatus(s), s == status)).toList(),
                found.getNumber(), found.getTotalPages());
    }

    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public void take(Long disputeId, AppUser me) {
        Dispute d = locked(disputeId, me);
        if (d.getStatus() != DisputeStatus.OPEN) {
            throw new ValidationException("Someone is already looking into this.");
        }
        d.setStatus(DisputeStatus.UNDER_REVIEW);
        audit.recordWithin(me.getId(), "DISPUTE_TAKEN", "Booking", d.getBooking().getId(), Map.of());
        tellSides(d, "Your dispute is being looked into",
                d.getBooking().getReference() + ": add anything we should know before we decide.");
    }

    /** Closes it, with a reason both sides read and, if it is upheld, money back for the customer. */
    @PreAuthorize("hasRole('ADMIN')")
    public void decide(Long disputeId, boolean uphold, String resolution, BigDecimal refund, AppUser me) {
        String said = ReviewService.text(resolution, 20, 2000, "The decision");
        BigDecimal amount = refund == null ? BigDecimal.ZERO : refund;
        if (!uphold && amount.signum() != 0) {
            throw new ValidationException("A dispute closed without action cannot carry a refund.");
        }
        Long owed = tx.execute(s -> {
            Dispute d = locked(disputeId, me);
            if (!d.getStatus().isLive()) {
                throw new ValidationException("This dispute has already been closed.");
            }
            Booking b = d.getBooking();
            Long refundId = amount.signum() == 0 ? null
                    : payments.oweForDispute(b.getId(), amount, "Dispute " + d.getId());
            d.setStatus(uphold ? DisputeStatus.RESOLVED : DisputeStatus.REJECTED);
            d.setResolution(said);
            d.setRefundAmount(refundId == null ? null : amount);
            d.setResolvedBy(users.getReferenceById(me.getId()));
            d.setResolvedAt(Instant.now());
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("status", d.getStatus().name());
            details.put("refund", amount);
            details.put("note", said);
            audit.recordWithin(me.getId(), "DISPUTE_DECIDED", "Booking", b.getId(), details);
            tellSides(d, "Your dispute has been decided", said);
            return refundId;
        });
        if (owed != null) {
            payments.send(owed);
        }
    }

    // ==== shared ============================================================================

    private Booking raisable(Booking b, String reference, Long userId) {
        if (b == null || !(isCustomer(b, userId) || b.getWarehouse().getOwner().getId().equals(userId))) {
            throw new NotFoundException("Booking", reference);
        }
        if (b.getConfirmedAt() == null) {
            throw new ValidationException("Only a booking that was confirmed can be disputed. "
                    + "For anything else, please contact us.");
        }
        if (LocalDate.now().isAfter(b.getEndDate().plusDays(DAYS_AFTER_STAY))) {
            throw new ValidationException("Disputes can be raised up to " + DAYS_AFTER_STAY
                    + " days after the last day of the stay.");
        }
        if (disputes.findByBookingIdOrderByIdDesc(b.getId()).stream().anyMatch(d -> d.getStatus().isLive())) {
            throw new ValidationException("There is already an open dispute on this booking. Add to that one.");
        }
        return b;
    }

    /** Anyone else is told it does not exist. */
    private Dispute visible(Long disputeId, AppUser me) {
        return disputes.findById(disputeId)
                .filter(d -> me.isAdmin() || isCustomer(d.getBooking(), me.getId())
                        || d.getBooking().getWarehouse().getOwner().getId().equals(me.getId()))
                .orElseThrow(() -> new NotFoundException("Dispute", disputeId));
    }

    private Dispute locked(Long disputeId, AppUser me) {
        disputes.findBookingId(disputeId).ifPresent(bookings::lockById);
        return visible(disputeId, me);
    }

    private static boolean isCustomer(Booking b, Long userId) {
        return b.getCustomer().getId().equals(userId);
    }

    private static String side(Booking b, User u) {
        if (isCustomer(b, u.getId())) {
            return "Customer, " + ReviewService.shortName(u.getFullName());
        }
        return b.getWarehouse().getOwner().getId().equals(u.getId())
                ? "Owner, " + ReviewService.shortName(u.getFullName()) : "SlotSpace";
    }

    private Row row(Dispute d) {
        return new Row(d.getId(), d.getBooking().getReference(), d.getBooking().getWarehouse().getName(),
                d.getDisputeType().label(), d.getStatus().label(), d.getStatus().tone(), d.getCreatedAt(),
                side(d.getBooking(), d.getRaisedBy()));
    }

    private void tellSides(Dispute d, String title, String body) {
        for (User u : List.of(d.getBooking().getCustomer(), d.getBooking().getWarehouse().getOwner())) {
            notifications.notify(u, NotificationType.DISPUTE_UPDATED, title, body, link(d));
        }
    }

    private void tellOthers(Dispute d, Long author, String title, String body) {
        Booking b = d.getBooking();
        boolean fromStaff = !isCustomer(b, author) && !b.getWarehouse().getOwner().getId().equals(author);
        if (!isCustomer(b, author)) {
            notifications.notify(b.getCustomer(), NotificationType.DISPUTE_UPDATED, title, body, link(d));
        }
        if (!b.getWarehouse().getOwner().getId().equals(author)) {
            notifications.notify(b.getWarehouse().getOwner(), NotificationType.DISPUTE_UPDATED, title, body, link(d));
        }
        if (!fromStaff) {
            notifications.notifyAdmins(NotificationType.DISPUTE_UPDATED, title, body, link(d));
        }
    }

    private static String link(Dispute d) {
        return "/disputes/" + d.getId();
    }

    private record Stored(String key, String name, String type) {}

    private void say(Dispute d, Long authorId, String body, boolean internal, Stored file) {
        DisputeMessage m = new DisputeMessage();
        m.setDispute(d);
        m.setAuthor(users.getReferenceById(authorId));
        m.setBody(body);
        m.setInternal(internal);
        if (file != null) {
            m.setAttachmentKey(file.key());
            m.setAttachmentName(file.name());
            m.setAttachmentType(file.type());
        }
        messages.save(m);
    }

    /** Kept exactly as sent, being evidence. Removed again if the message itself is refused. */
    private <T> T withFile(WarehouseFileService.Upload file, java.util.function.Function<Stored, T> work) {
        if (file == null) {
            return work.apply(null);
        }
        String name = WarehouseFileService.clean(file.name());
        if (file.content().length > WarehouseFileService.MAX_BYTES) {
            throw new ValidationException(name + " is larger than 10 MB.");
        }
        FileKind kind = FileKind.of(file.content())
                .orElseThrow(() -> new ValidationException(name + " is not a PDF, JPEG or PNG file."));
        Stored stored = new Stored("documents/" + UUID.randomUUID() + "." + kind.extension(), name, kind.contentType());
        store.put(stored.key(), file.content(), stored.type());
        try {
            return work.apply(stored);
        } catch (RuntimeException e) {
            try {
                store.delete(stored.key());
            } catch (RuntimeException again) {
                log.warn("Could not delete unreferenced file {}", stored.key(), again);
            }
            throw e;
        }
    }
}
