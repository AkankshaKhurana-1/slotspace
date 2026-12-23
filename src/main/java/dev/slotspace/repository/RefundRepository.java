package dev.slotspace.repository;

import dev.slotspace.domain.Refund;
import dev.slotspace.domain.enums.RefundCause;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface RefundRepository extends JpaRepository<Refund, Long> {

    List<Refund> findByPaymentIdOrderByIdAsc(Long paymentId);

    /** Whether a cancellation's refund was ever decided. One that failed is retried, not decided again. */
    boolean existsByPaymentIdAndCause(Long paymentId, RefundCause cause);

    /** Everything sent back or promised so far. */
    @Query("select coalesce(sum(r.amount), 0) from Refund r where r.payment.id = :id and r.status in ('PENDING', 'PROCESSED')")
    BigDecimal committed(@Param("id") Long paymentId);

    @Query("select coalesce(sum(r.amount), 0) from Refund r where r.payment.id = :id and r.status = 'PROCESSED'")
    BigDecimal returned(@Param("id") Long paymentId);

    @Query("select r.payment.booking.id from Refund r where r.id = :id")
    Optional<Long> findBookingId(@Param("id") Long refundId);

    @Query("select r.id from Refund r where r.status = 'PENDING' and r.payment.testMode = :testMode")
    List<Long> findPending(@Param("testMode") boolean testMode);

    @Query("""
           select r from Refund r join fetch r.payment p join fetch p.booking b
             join fetch b.customer join fetch b.warehouse
           where r.status in ('PENDING', 'FAILED') order by r.id
           """)
    List<Refund> findUnfinished();

    /** Returns 1 to the single caller that may now talk to the provider about this refund. */
    @Modifying
    @Query("""
           update Refund r set r.attemptedAt = :now
           where r.id = :id and r.status = 'PENDING' and (r.attemptedAt is null or r.attemptedAt < :stale)
           """)
    int claim(@Param("id") Long id, @Param("now") Instant now, @Param("stale") Instant stale);
}
