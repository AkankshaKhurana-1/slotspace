package dev.slotspace.repository;

import dev.slotspace.domain.Dispute;
import dev.slotspace.domain.enums.DisputeStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DisputeRepository extends JpaRepository<Dispute, Long> {
    List<Dispute> findByBookingId(Long bookingId);
    Page<Dispute> findByStatus(DisputeStatus status, Pageable pageable);
    long countByStatus(DisputeStatus status);
    Page<Dispute> findByRaisedById(Long userId, Pageable pageable);
}
