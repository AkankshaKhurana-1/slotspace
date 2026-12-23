package dev.slotspace.service;

import dev.slotspace.domain.Notification;
import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.UserStatus;
import dev.slotspace.repository.NotificationRepository;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.support.NotFoundException;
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

    /** A long warehouse name must not make the action it reports fail. */
    private static String fit(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    public boolean isEmailConfigured() {
        return mailHost != null && !mailHost.isBlank();
    }

    @Transactional
    public Notification notify(User user, NotificationType type, String title, String body, String link) {
        Notification n = new Notification();
        n.setUser(user);
        n.setType(type);
        n.setTitle(fit(title, 190));
        n.setBody(fit(body, 1024));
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

    /** Marks it read and returns where it leads: always a page of this site. */
    @Transactional
    public String open(Long notificationId, Long userId) {
        Notification n = notifications.findById(notificationId)
                .filter(x -> x.getUser().getId().equals(userId))
                .orElseThrow(() -> new NotFoundException("Notification", notificationId));
        if (n.getReadAt() == null) {
            n.setReadAt(Instant.now());
        }
        String link = n.getLink();
        boolean local = link != null && link.startsWith("/") && !link.startsWith("//") && !link.contains("\\");
        return local ? link : "/notifications";
    }

    /** Every active administrator, told the same thing. */
    @Transactional
    public void notifyAdmins(NotificationType type, String title, String body, String link) {
        for (User admin : users.findByRoleAndStatus(Role.ADMIN, UserStatus.ACTIVE)) {
            notify(admin, type, title, body, link);
        }
    }

    @Transactional
    public int markAllRead(Long userId) {
        return notifications.markAllRead(userId, Instant.now());
    }
}
