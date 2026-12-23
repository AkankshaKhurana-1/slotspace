package dev.slotspace.repository;

import dev.slotspace.domain.RecommendationRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RecommendationRequestRepository extends JpaRepository<RecommendationRequest, Long> {
    List<RecommendationRequest> findTop10ByCustomerIdOrderByCreatedAtDesc(Long customerId);
}
