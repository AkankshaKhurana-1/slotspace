package dev.slotspace.repository;

import dev.slotspace.domain.Payment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByProviderOrderId(String providerOrderId);

    Optional<Payment> findByProviderPaymentId(String providerPaymentId);

    /** The booking to lock before the payment itself is read. */
    @Query("select p.booking.id from Payment p where p.providerOrderId = :orderId")
    Optional<Long> findBookingIdByOrder(@Param("orderId") String orderId);

    /** At most one, by {@code uk_payment_open}. */
    @Query("select p from Payment p where p.booking.id = :id and p.status in ('CREATED', 'PENDING', 'PAID')")
    Optional<Payment> findOpenFor(@Param("id") Long bookingId);

    /** The payment that was received, however much of it has since gone back. */
    Optional<Payment> findFirstByBookingIdAndPaidAtIsNotNullOrderByIdDesc(Long bookingId);

    List<Payment> findByBookingIdOrderByCreatedAtDesc(Long bookingId);

    @Query("""
           select p from Payment p join fetch p.booking b join fetch b.warehouse
           where b.customer.id = :customerId and p.paidAt is not null
           order by p.paidAt desc
           """)
    List<Payment> findPaidBy(@Param("customerId") Long customerId, Pageable pageable);

    /** Orders whose outcome is not known yet, closed bookings included: money can arrive late. */
    @Query("""
           select p.providerOrderId from Payment p
           where p.paidAt is null and p.createdAt > :since and p.testMode = :testMode
             and p.providerOrderId is not null
           order by p.createdAt
           """)
    List<String> findUnsettledOrders(@Param("since") Instant since, @Param("testMode") boolean testMode);
}
