package dev.slotspace.service;

import dev.slotspace.domain.Notification;
import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.repository.NotificationRepository;
import dev.slotspace.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * In-app notifications. Email is sent only when SMTP is configured; when it is
 * not, nothing claims an email was sent.
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notifications;
    private final UserRepository users;
    private final String mailHost;

    public NotificationService(NotificationRepository notifications,
                               UserRepository users,
                               @Value("${spring.mail.host:}") String mailHost) {
        this.notifications = notifications;
        this.users = users;
        this.mailHost = mailHost;
    }

    public boolean isEmailConfigured() {
        return mailHost != null && !mailHost.isBlank();
    }

    @Transactional
    public Notification notify(User user, NotificationType type, String title, String body, String link) {
        Notification n = new Notification();
        n.setUser(user);
        n.setType(type);
        n.setTitle(title);
        n.setBody(body);
        n.setLink(link);
        Notification saved = notifications.save(n);
        if (!isEmailConfigured()) {
            log.debug("In-app notification only ({}): SMTP is not configured", type);
        }
        return saved;
    }

    @Transactional
    public void notifyUserId(Long userId, NotificationType type, String title, String body, String link) {
        users.findById(userId).ifPresent(u -> notify(u, type, title, body, link));
    }

    @Transactional(readOnly = true)
    public Page<Notification> list(Long userId, Pageable pageable) {
        return notifications.findByUserIdOrderByCreatedAtDesc(userId, pageable);
    }

    @Transactional(readOnly = true)
    public List<Notification> recent(Long userId) {
        return notifications.findTop8ByUserIdOrderByCreatedAtDesc(userId);
    }

    @Transactional(readOnly = true)
    public long unreadCount(Long userId) {
        return notifications.countByUserIdAndReadAtIsNull(userId);
    }

    @Transactional
    public void markRead(Long notificationId, Long userId) {
        notifications.findById(notificationId)
                .filter(n -> n.getUser().getId().equals(userId))
                .ifPresent(n -> {
                    n.setReadAt(Instant.now());
                    notifications.save(n);
                });
    }

    @Transactional
    public int markAllRead(Long userId) {
        return notifications.markAllRead(userId, Instant.now());
    }
}
