package dev.slotspace.repository;

import dev.slotspace.domain.Dispute;
import dev.slotspace.domain.enums.DisputeStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface DisputeRepository extends JpaRepository<Dispute, Long> {

    List<Dispute> findByBookingIdOrderByIdDesc(Long bookingId);

    Page<Dispute> findByStatusOrderById(DisputeStatus status, Pageable pageable);

    long countByStatus(DisputeStatus status);

    /** The row to lock before a dispute is changed: money and disputes share it. */
    @Query("select d.booking.id from Dispute d where d.id = :id")
    Optional<Long> findBookingId(@Param("id") Long disputeId);

    /** Every dispute a person is a side of, whoever raised it. */
    @Query("""
           select d from Dispute d join d.booking b
           where b.customer.id = :userId or b.warehouse.owner.id = :userId order by d.id desc
           """)
    List<Dispute> findInvolving(@Param("userId") Long userId, Pageable pageable);
}
