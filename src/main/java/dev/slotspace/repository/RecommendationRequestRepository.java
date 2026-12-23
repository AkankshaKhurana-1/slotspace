package dev.slotspace.repository;

import dev.slotspace.domain.RecommendationRequest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface RecommendationRequestRepository extends JpaRepository<RecommendationRequest, Long> {
    Optional<RecommendationRequest> findFirstByCustomerIdOrderByCreatedAtDescIdDesc(Long customerId);

    /** Their results go with them: the database cascades. */
    @Modifying
    @Query(value = """
            DELETE FROM recommendation_requests WHERE customer_id = :customer AND id NOT IN
              (SELECT id FROM recommendation_requests WHERE customer_id = :customer ORDER BY created_at DESC, id DESC LIMIT :kept)
            """, nativeQuery = true)
    void keepLatest(@Param("customer") Long customerId, @Param("kept") int kept);
}
