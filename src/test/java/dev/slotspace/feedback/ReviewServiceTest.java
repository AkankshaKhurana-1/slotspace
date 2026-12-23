package dev.slotspace.feedback;

import dev.slotspace.domain.Booking;
import dev.slotspace.domain.Review;
import dev.slotspace.domain.User;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.ReviewStatus;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.ReviewRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.service.AuditService;
import dev.slotspace.service.NotificationService;
import dev.slotspace.service.feedback.ReviewService;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Reviews come from people who stayed, and owners cannot make them go away. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReviewServiceTest {

    private static final String BODY = "Dry, clean and easy to reach by truck.";

    @Mock ReviewRepository reviews;
    @Mock BookingRepository bookings;
    @Mock WarehouseRepository warehouses;
    @Mock NotificationService notifications;
    @Mock AuditService audit;

    private ReviewService service;
    private Booking stay;
    private Review review;

    @BeforeEach
    void setUp() {
        service = new ReviewService(reviews, bookings, warehouses, notifications, audit);
        Warehouse w = new Warehouse();
        w.setId(9L);
        w.setName("Shed");
        w.setOwner(user(2L, "Harpreet Singh"));
        stay = new Booking();
        stay.setId(5L);
        stay.setReference("SS-1");
        stay.setCustomer(user(1L, "Nikhil Kumar Agarwal"));
        stay.setWarehouse(w);
        stay.setEndDate(LocalDate.of(2026, 5, 31));
        stay.setStatus(BookingStatus.COMPLETED);
        review = new Review();
        review.setBooking(stay);
        review.setWarehouse(w);
        review.setCustomer(stay.getCustomer());
        review.setRating((short) 1);
        review.setBody(BODY);
        when(bookings.findIdByReference("SS-1")).thenReturn(Optional.of(5L));
        when(bookings.lockById(5L)).thenReturn(Optional.of(stay));
        when(reviews.findByBookingId(5L)).thenReturn(Optional.of(review));
        when(reviews.findById(7L)).thenReturn(Optional.of(review));
    }

    @ParameterizedTest
    @EnumSource(value = BookingStatus.class, names = "COMPLETED", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("only a finished stay can be reviewed")
    void onlyAfterTheStay(BookingStatus status) {
        stay.setStatus(status);
        assertThatThrownBy(() -> service.write("SS-1", 1L, 5, null, BODY)).isInstanceOf(ValidationException.class);
        verify(reviews, never()).save(any());
    }

    @Test
    @DisplayName("not by the owner, not by a stranger, and not twice")
    void onlyByTheCustomerOnce() {
        for (Long someone : List.of(2L, 3L)) {
            assertThatThrownBy(() -> service.write("SS-1", someone, 5, null, BODY))
                    .isInstanceOf(NotFoundException.class);
        }
        when(reviews.existsByBookingId(5L)).thenReturn(true);
        assertThatThrownBy(() -> service.write("SS-1", 1L, 5, null, BODY)).hasMessageContaining("already");
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 6, 65537})
    @DisplayName("a rating is one to five, whatever the form sends")
    void ratingBounds(int rating) {
        assertThatThrownBy(() -> service.write("SS-1", 1L, rating, null, BODY)).hasMessageContaining("1 to 5");
    }

    @Test
    @DisplayName("the warehouse is locked before its rating is counted again")
    void countsUnderLock() {
        service.write("SS-1", 1L, 4, " ", BODY);
        InOrder order = inOrder(reviews, warehouses);
        order.verify(reviews).save(any());
        order.verify(warehouses).lockById(9L);
        order.verify(reviews).recount(9L);
    }

    @Test
    @DisplayName("reporting a review does not take it down")
    void reportingChangesNothing() {
        service.report("SS-1", 2L, "It is bad for my business.");
        assertThat(review.getStatus()).isEqualTo(ReviewStatus.PUBLISHED);
        verify(reviews, never()).recount(any());
        assertThatThrownBy(() -> service.report("SS-1", 2L, "It is bad for my business.")).hasMessageContaining("already");
    }

    @Test
    @DisplayName("a review an administrator kept cannot be reported over and over")
    void keptMeansKept() {
        review.setReportedAt(Instant.now());
        service.moderate(7L, true, "Harsh, but about the stay.", 99L);
        assertThat(review.getStatus()).isEqualTo(ReviewStatus.PUBLISHED);
        assertThatThrownBy(() -> service.report("SS-1", 2L, "Please look once more.")).hasMessageContaining("already");
    }

    @Test
    @DisplayName("the public sees a first name and an initial, never the whole name")
    void namesAreShort() {
        when(reviews.findPublished(any(), any())).thenReturn(List.of(review));
        assertThat(service.published(9L).get(0).by()).isEqualTo("Nikhil A.");
        review.getCustomer().setFullName("Madhu");
        assertThat(service.published(9L).get(0).by()).isEqualTo("Madhu");
        review.getCustomer().setFullName(" सुरेश  कुमार ");
        assertThat(service.published(9L).get(0).by()).isEqualTo("सुरेश क.");
    }

    private static User user(Long id, String name) {
        User u = new User();
        u.setId(id);
        u.setFullName(name);
        return u;
    }
}
