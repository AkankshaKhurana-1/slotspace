package dev.slotspace.web.controller;

import dev.slotspace.domain.Notification;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.NotificationService;
import dev.slotspace.support.AccessDeniedDomainException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Where the bell leads: a person's own notifications, for every role. */
@Controller
@RequestMapping("/notifications")
public class NotificationController {

    private final NotificationService notifications;

    public NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping
    public String list(@RequestParam(defaultValue = "0") int page, Model model) {
        Page<Notification> found = notifications.list(me(), PageRequest.of(Math.max(0, page), 20));
        model.addAttribute("items", found.getContent());
        model.addAttribute("page", found.getNumber());
        model.addAttribute("pageCount", found.getTotalPages());
        return "notifications";
    }

    /** Marks one read and goes where it points. */
    @PostMapping("/{notificationId}/open")
    public String open(@PathVariable Long notificationId) {
        return "redirect:" + notifications.open(notificationId, me());
    }

    @PostMapping("/read-all")
    public String readAll() {
        notifications.markAllRead(me());
        return "redirect:/notifications";
    }

    private Long me() {
        return CurrentUser.get().map(AppUser::getId).orElseThrow(
                () -> new AccessDeniedDomainException("Sign in to see your notifications."));
    }
}
