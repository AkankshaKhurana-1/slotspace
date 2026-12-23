package dev.slotspace.repository;

import dev.slotspace.domain.DisputeMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface DisputeMessageRepository extends JpaRepository<DisputeMessage, Long> {

    @Query("select m from DisputeMessage m join fetch m.author where m.dispute.id = :id order by m.id")
    List<DisputeMessage> findFor(@Param("id") Long disputeId);

    long countByDisputeId(Long disputeId);
}
