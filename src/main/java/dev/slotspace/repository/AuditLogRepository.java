package dev.slotspace.repository;

import dev.slotspace.domain.AuditLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    List<AuditLog> findTop50ByEntityTypeAndEntityIdOrderByCreatedAtDescIdDesc(String entityType, Long entityId);

    @Query("""
           select a from AuditLog a
           where (:action is null or lower(a.action) like lower(concat('%', :action, '%')))
             and (:entityType is null or a.entityType = :entityType)
           order by a.createdAt desc
           """)
    Page<AuditLog> search(@Param("action") String action,
                          @Param("entityType") String entityType,
                          Pageable pageable);
}
