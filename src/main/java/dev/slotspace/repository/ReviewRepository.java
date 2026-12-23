package dev.slotspace.repository;

import dev.slotspace.domain.Review;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ReviewRepository extends JpaRepository<Review, Long> {

    boolean existsByBookingId(Long bookingId);

    Optional<Review> findByBookingId(Long bookingId);

    @Query("""
           select r from Review r join fetch r.customer join fetch r.booking
           where r.warehouse.id = :id and r.status = 'PUBLISHED' order by r.id desc
           """)
    List<Review> findPublished(@Param("id") Long warehouseId, Pageable pageable);

    /** Reported first and longest-waiting first, or everything hidden. */
    @Query("""
           select r from Review r join fetch r.customer join fetch r.booking join fetch r.warehouse
           where (:hidden = true and r.status = 'HIDDEN')
              or (:hidden = false and r.status = 'PUBLISHED' and r.reportedAt is not null)
           order by r.reportedAt, r.id
           """)
    List<Review> findForModeration(@Param("hidden") boolean hidden, Pageable pageable);

    /**
     * Counts again from the reviews themselves rather than adjusting the old
     * figure. Lock the warehouse first, or two reviews at once each miss the other.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
           update warehouses w set
             rating_count   = (select count(*) from reviews r where r.warehouse_id = w.id and r.status = 'PUBLISHED'),
             rating_average = coalesce((select round(avg(r.rating), 2) from reviews r
                                         where r.warehouse_id = w.id and r.status = 'PUBLISHED'), 0)
           where w.id = :id
           """, nativeQuery = true)
    void recount(@Param("id") Long warehouseId);
}
