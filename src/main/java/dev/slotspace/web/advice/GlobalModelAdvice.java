package dev.slotspace.web.advice;

import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.NotificationService;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Values every page may need: the unread badge and the signed-in user. */
@ControllerAdvice(basePackages = "dev.slotspace.web.controller")
public class GlobalModelAdvice {

    private final NotificationService notifications;

    public GlobalModelAdvice(NotificationService notifications) {
        this.notifications = notifications;
    }

    @ModelAttribute("unreadCount")
    public Long unreadCount() {
        return CurrentUser.id().map(notifications::unreadCount).orElse(null);
    }

    @ModelAttribute("me")
    public AppUser me() {
        return CurrentUser.get().orElse(null);
    }
}
