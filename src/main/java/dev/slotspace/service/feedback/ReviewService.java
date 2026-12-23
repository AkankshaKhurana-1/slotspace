package dev.slotspace.service.feedback;

import dev.slotspace.domain.Booking;
import dev.slotspace.domain.Review;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.domain.enums.ReviewStatus;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.ReviewRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.service.AuditService;
import dev.slotspace.service.NotificationService;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.ValidationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

/**
 * Reviews by people who stayed.
 *
 * <p>An owner can answer a review and can ask an administrator to look at it,
 * but cannot take it down, and asking does not take it down either. Otherwise
 * every honest complaint would vanish while it waited.
 */
@Service
public class ReviewService {

    /** @param by first name and initial: enough to be a person, not enough to find them */
    public record Shown(int rating, String title, String body, String by, YearMonth stayed,
                        String answer, Instant writtenAt) {}

    /** The review as its own customer, owner or an administrator sees it on the booking. */
    public record OnBooking(int rating, String title, String body, boolean hidden, String hiddenWhy,
                            String answer, boolean canAnswer, boolean canReport, boolean reported) {}

    public record ToModerate(Long id, String reference, String warehouse, String slug, String customer, int rating,
                             String title, String body, String answer, String reportReason, Instant reportedAt,
                             String moderationNote) {}

    public record Subject(String reference, String warehouse, String zone, String signedAs) {}

    private final ReviewRepository reviews;
    private final BookingRepository bookings;
    private final WarehouseRepository warehouses;
    private final NotificationService notifications;
    private final AuditService audit;

    public ReviewService(ReviewRepository reviews, BookingRepository bookings, WarehouseRepository warehouses,
                         NotificationService notifications, AuditService audit) {
        this.reviews = reviews;
        this.bookings = bookings;
        this.warehouses = warehouses;
        this.notifications = notifications;
        this.audit = audit;
    }

    // ---- writing -----------------------------------------------------------

    @Transactional(readOnly = true)
    public Subject subject(String reference, Long customerId) {
        Booking b = reviewable(bookings.findByReference(reference).orElse(null), reference, customerId);
        return new Subject(b.getReference(), b.getWarehouse().getName(), b.getZone().getCode(),
                shortName(b.getCustomer().getFullName()));
    }

    @Transactional
    public void write(String reference, Long customerId, int rating, String title, String body) {
        Booking b = reviewable(lock(reference), reference, customerId);
        if (rating < 1 || rating > 5) {
            throw new ValidationException("Choose from 1 to 5 stars.");
        }
        String said = text(body, 20, 2000, "Your review");
        String head = title == null || title.isBlank() ? null : text(title, 1, 120, "The headline");

        Review r = new Review();
        r.setBooking(b);
        r.setWarehouse(b.getWarehouse());
        r.setCustomer(b.getCustomer());
        r.setRating((short) rating);
        r.setTitle(head);
        r.setBody(said);
        reviews.save(r);
        recount(b.getWarehouse().getId());
        notifications.notify(b.getWarehouse().getOwner(), NotificationType.REVIEW_RECEIVED,
                "New " + rating + "-star review", b.getWarehouse().getName() + ": " + said, link(b));
        audit.recordWithin(customerId, "REVIEW_WRITTEN", "Booking", b.getId(), Map.of("rating", rating));
    }

    @Transactional
    public void answer(String reference, Long ownerId, String answer) {
        Review r = ofOwner(reference, ownerId);
        if (r.getOwnerResponse() != null) {
            throw new ValidationException("You have already answered this review.");
        }
        r.setOwnerResponse(text(answer, 10, 1000, "Your answer"));
        r.setOwnerRespondedAt(Instant.now());
        notifications.notify(r.getCustomer(), NotificationType.REVIEW_ANSWERED, "The owner answered your review",
                r.getOwnerResponse(), link(r.getBooking()));
    }

    /** Asks for a second look. The review stays where it is. */
    @Transactional
    public void report(String reference, Long ownerId, String why) {
        Review r = ofOwner(reference, ownerId);
        if (r.getReportedAt() != null || r.getModerationNote() != null) {
            throw new ValidationException("This review has already been reported.");
        }
        r.setReportReason(text(why, 10, 500, "The reason"));
        r.setReportedAt(Instant.now());
        notifications.notifyAdmins(NotificationType.REVIEW_REPORTED, "A review was reported",
                r.getWarehouse().getName() + ": " + r.getReportReason(), "/admin/reviews");
    }

    // ---- moderating -----------------------------------------------------------

    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('ADMIN')")
    public List<ToModerate> forModeration(boolean hidden) {
        return reviews.findForModeration(hidden, PageRequest.of(0, 100)).stream()
                .map(r -> new ToModerate(r.getId(), r.getBooking().getReference(), r.getWarehouse().getName(),
                        r.getWarehouse().getSlug(), r.getCustomer().getFullName(), r.getRating(), r.getTitle(),
                        r.getBody(), r.getOwnerResponse(), r.getReportReason(), r.getReportedAt(),
                        r.getModerationNote()))
                .toList();
    }

    @Transactional
    @PreAuthorize("hasRole('ADMIN')")
    public void moderate(Long reviewId, boolean keep, String note, Long adminId) {
        Long bookingId = reviews.findById(reviewId).map(r -> r.getBooking().getId())
                .orElseThrow(() -> new NotFoundException("Review", reviewId));
        bookings.lockById(bookingId);
        Review r = reviews.findById(reviewId).orElseThrow();
        String said = text(note, 10, 500, "The reason");
        boolean wasHidden = r.getStatus() == ReviewStatus.HIDDEN;
        r.setStatus(keep ? ReviewStatus.PUBLISHED : ReviewStatus.HIDDEN);
        r.setReportedAt(null);
        r.setModerationNote(said);
        recount(r.getWarehouse().getId());
        audit.recordWithin(adminId, keep ? "REVIEW_KEPT" : "REVIEW_HIDDEN", "Booking", bookingId,
                Map.of("note", said));
        if (!keep) {
            notifications.notify(r.getCustomer(), NotificationType.REVIEW_HIDDEN, "Your review was taken down",
                    said, link(r.getBooking()));
        } else if (!wasHidden) {
            notifications.notify(r.getWarehouse().getOwner(), NotificationType.REVIEW_REPORTED,
                    "The review you reported stays up", said, link(r.getBooking()));
        }
    }

    // ---- showing ----------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<Shown> published(Long warehouseId) {
        return reviews.findPublished(warehouseId, PageRequest.of(0, 30)).stream()
                .map(r -> new Shown(r.getRating(), r.getTitle(), r.getBody(), shortName(r.getCustomer().getFullName()),
                        YearMonth.from(r.getBooking().getEndDate()), r.getOwnerResponse(), r.getCreatedAt()))
                .toList();
    }

    /** Null when there is none. The caller has checked that the viewer may see the booking. */
    @Transactional(readOnly = true)
    public OnBooking onBooking(Long bookingId, Long viewerId) {
        return reviews.findByBookingId(bookingId).map(r -> {
            boolean owner = r.getWarehouse().getOwner().getId().equals(viewerId);
            boolean hidden = r.getStatus() == ReviewStatus.HIDDEN;
            return new OnBooking(r.getRating(), r.getTitle(), r.getBody(), hidden,
                    hidden ? r.getModerationNote() : null, r.getOwnerResponse(),
                    owner && !hidden && r.getOwnerResponse() == null,
                    owner && !hidden && r.getReportedAt() == null && r.getModerationNote() == null,
                    owner && r.getReportedAt() != null);
        }).orElse(null);
    }

    // ---- shared -------------------------------------------------------------------

    private Booking reviewable(Booking b, String reference, Long customerId) {
        if (b == null || !b.getCustomer().getId().equals(customerId)) {
            throw new NotFoundException("Booking", reference);
        }
        if (b.getStatus() != BookingStatus.COMPLETED) {
            throw new ValidationException("You can review a stay once it has finished.");
        }
        if (reviews.existsByBookingId(b.getId())) {
            throw new ValidationException("You have already reviewed this stay.");
        }
        return b;
    }

    private Review ofOwner(String reference, Long ownerId) {
        Booking b = lock(reference);
        return (b == null ? java.util.Optional.<Review>empty() : reviews.findByBookingId(b.getId()))
                .filter(r -> r.getWarehouse().getOwner().getId().equals(ownerId))
                .filter(r -> r.getStatus() == ReviewStatus.PUBLISHED)
                .orElseThrow(() -> new NotFoundException("Review", reference));
    }

    private Booking lock(String reference) {
        return bookings.findIdByReference(reference).flatMap(bookings::lockById).orElse(null);
    }

    private void recount(Long warehouseId) {
        warehouses.lockById(warehouseId);
        reviews.recount(warehouseId);
    }

    private static String link(Booking b) {
        return "/bookings/" + b.getReference();
    }

    static String text(String value, int min, int max, String what) {
        String t = value == null ? "" : value.strip();
        if (t.length() < min || t.length() > max) {
            throw new ValidationException(what + " needs between " + min + " and " + max + " characters.");
        }
        return t;
    }

    static String shortName(String fullName) {
        String[] parts = fullName.strip().split("\\s+");
        String last = parts[parts.length - 1];
        return parts.length == 1 ? parts[0] : parts[0] + " " + last.substring(0, last.offsetByCodePoints(0, 1)) + ".";
    }
}
