package dev.slotspace.repository;

import dev.slotspace.domain.SearchHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SearchHistoryRepository extends JpaRepository<SearchHistory, Long> {
    List<SearchHistory> findTop5ByCustomerIdOrderByCreatedAtDesc(Long customerId);
}
