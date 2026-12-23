package dev.slotspace.repository;

import dev.slotspace.domain.GoodsCategory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface GoodsCategoryRepository extends JpaRepository<GoodsCategory, Long> {
    Optional<GoodsCategory> findByCodeIgnoreCase(String code);
    List<GoodsCategory> findByActiveTrueOrderByNameAsc();
    boolean existsByCodeIgnoreCase(String code);
}
