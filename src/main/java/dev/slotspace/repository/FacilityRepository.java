package dev.slotspace.repository;

import dev.slotspace.domain.Facility;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface FacilityRepository extends JpaRepository<Facility, Long> {
    Optional<Facility> findByCodeIgnoreCase(String code);
    List<Facility> findByActiveTrueOrderByGroupingAscNameAsc();
    boolean existsByCodeIgnoreCase(String code);
}
