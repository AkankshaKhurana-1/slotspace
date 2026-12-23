package dev.slotspace.repository;

import dev.slotspace.domain.Review;
import dev.slotspace.domain.enums.ReviewStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ReviewRepository extends JpaRepository<Review, Long> {

    boolean existsByBookingId(Long bookingId);

    Optional<Review> findByBookingId(Long bookingId);

    List<Review> findByWarehouseIdAndStatusOrderByCreatedAtDesc(Long warehouseId, ReviewStatus status);

    Page<Review> findByStatus(ReviewStatus status, Pageable pageable);

    @Query("""
           select coalesce(avg(r.rating), 0), count(r)
           from Review r
           where r.warehouse.id = :warehouseId and r.status = 'PUBLISHED'
           """)
    Object[] ratingSummary(@Param("warehouseId") Long warehouseId);
}
