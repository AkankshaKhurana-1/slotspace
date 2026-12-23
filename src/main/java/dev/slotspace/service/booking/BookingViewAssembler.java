package dev.slotspace.service.booking;

import dev.slotspace.domain.Booking;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.dto.response.BookingCardView;
import dev.slotspace.domain.BookingStatusHistory;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.BookingStatusHistoryRepository;
import dev.slotspace.repository.ReviewRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Turns bookings into flat views, and decides which actions the viewer may
 * take. The same rules are enforced again in {@link BookingService}: this only
 * decides which buttons to draw.
 */
@Service
public class BookingViewAssembler {

    /** States a booking can still be cancelled from. */
    private static final java.util.EnumSet<BookingStatus> CANCELLABLE = java.util.EnumSet.of(
            BookingStatus.REQUESTED, BookingStatus.OWNER_APPROVED,
            BookingStatus.PAYMENT_PENDING, BookingStatus.CONFIRMED);

    private final ReviewRepository reviews;
    private final BookingRepository bookings;
    private final BookingStatusHistoryRepository history;

    public BookingViewAssembler(ReviewRepository reviews, BookingRepository bookings,
                                BookingStatusHistoryRepository history) {
        this.reviews = reviews;
        this.bookings = bookings;
        this.history = history;
    }

    // Fetching and mapping happen in one transaction on purpose. Fetching in
    // one and mapping in another leaves detached proxies, and the lazy
    // warehouse then cannot be read — open-in-view is off.

    @Transactional(readOnly = true)
    public Page<BookingCardView> pageForCustomer(Long customerId, Pageable pageable, Role role) {
        return bookings.findByCustomerIdOrderByCreatedAtDesc(customerId, pageable)
                .map(b -> toView(b, customerId, role));
    }

    @Transactional(readOnly = true)
    public Page<BookingCardView> pageForOwner(Long ownerId, Pageable pageable, Role role) {
        return bookings.findByWarehouseOwnerIdOrderByCreatedAtDesc(ownerId, pageable)
                .map(b -> toView(b, ownerId, role));
    }

    @Transactional(readOnly = true)
    public List<BookingCardView> recentForCustomer(Long customerId, Pageable pageable, Role role) {
        return bookings.findByCustomerIdOrderByCreatedAtDesc(customerId, pageable)
                .map(b -> toView(b, customerId, role)).getContent();
    }

    @Transactional(readOnly = true)
    public List<BookingCardView> recentForOwner(Long ownerId, Pageable pageable, Role role) {
        return bookings.findByWarehouseOwnerIdOrderByCreatedAtDesc(ownerId, pageable)
                .map(b -> toView(b, ownerId, role)).getContent();
    }

    /** The booking and its history together, so neither detaches. */
    public record Detail(BookingCardView booking, List<BookingStatusHistory> timeline) {}

    @Transactional(readOnly = true)
    public Detail detail(Booking fetched, Long viewerId, Role role) {
        return new Detail(toView(fetched, viewerId, role),
                history.findByBookingIdOrderByCreatedAtAsc(fetched.getId()));
    }

    @Transactional(readOnly = true)
    public List<BookingCardView> toViews(List<Booking> bookings, Long viewerId, Role viewerRole) {
        return bookings.stream().map(b -> toView(b, viewerId, viewerRole)).toList();
    }

    @Transactional(readOnly = true)
    public BookingCardView toView(Booking b, Long viewerId, Role viewerRole) {
        boolean isCustomer = b.getCustomer().getId().equals(viewerId);
        boolean isOwner = b.getWarehouse().getOwner().getId().equals(viewerId);
        BookingStatus s = b.getStatus();

        return new BookingCardView(
                b.getId(),
                b.getReference(),
                s.name(),
                label(s),
                b.getWarehouse().getName(),
                b.getWarehouse().getSlug(),
                b.getWarehouse().getCity(),
                b.getZone().getCode(),
                b.getZone().getName(),
                b.getStartDate(),
                b.getEndDate(),
                b.getAreaSqft(),
                b.getGoodsCategory() == null ? null : b.getGoodsCategory().getName(),
                b.getGoodsDescription(),
                b.getPriceTotal(),
                b.getCurrency(),
                // An owner sees who is asking; a customer does not see other customers.
                isOwner || viewerRole == Role.ADMIN ? b.getCustomer().getFullName() : null,
                isOwner || viewerRole == Role.ADMIN ? b.getCustomer().getEmail() : null,
                b.getOwnerDecisionNote(),
                b.getCancellationReason(),
                isOwner && s == BookingStatus.REQUESTED,
                isOwner && s == BookingStatus.REQUESTED,
                isCustomer && (s == BookingStatus.OWNER_APPROVED || s == BookingStatus.PAYMENT_PENDING),
                (isCustomer || isOwner || viewerRole == Role.ADMIN) && CANCELLABLE.contains(s),
                isCustomer && s == BookingStatus.COMPLETED
                        && !reviews.existsByBookingId(b.getId()));
    }

    private String label(BookingStatus s) {
        return switch (s) {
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
}
