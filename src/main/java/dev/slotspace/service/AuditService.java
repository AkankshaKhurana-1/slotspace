package dev.slotspace.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.slotspace.domain.AuditLog;
import dev.slotspace.repository.AuditLogRepository;
import dev.slotspace.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/** Records administrator and lifecycle actions. Never writes credentials or payment secrets. */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final AuditLogRepository auditLogs;
    private final UserRepository users;
    private final ObjectMapper objectMapper;

    public AuditService(AuditLogRepository auditLogs, UserRepository users, ObjectMapper objectMapper) {
        this.auditLogs = auditLogs;
        this.users = users;
        this.objectMapper = objectMapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(Long actorId, String action, String entityType, Long entityId,
                       Map<String, ?> details, String ipAddress) {
        try {
            AuditLog entry = new AuditLog();
            if (actorId != null) {
                users.findById(actorId).ifPresent(entry::setActor);
            }
            entry.setAction(action);
            entry.setEntityType(entityType);
            entry.setEntityId(entityId);
            entry.setIpAddress(ipAddress);
            if (details != null && !details.isEmpty()) {
                entry.setDetails(objectMapper.writeValueAsString(details));
            }
            auditLogs.save(entry);
        } catch (Exception e) {
            // Auditing must never break the operation it records.
            log.warn("Could not write audit entry {} for {} {}", action, entityType, entityId, e);
        }
    }

    public void record(Long actorId, String action, String entityType, Long entityId) {
        record(actorId, action, entityType, entityId, null, null);
    }
}
