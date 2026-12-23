package dev.slotspace.web.controller;

import dev.slotspace.domain.User;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.enums.NotificationType;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.UserStatus;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.repository.FacilityRepository;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.NotificationService;
import dev.slotspace.service.PlatformSettings;
import dev.slotspace.service.PlatformStatsService;
import dev.slotspace.service.WarehouseCardAssembler;
import dev.slotspace.service.assistant.HelpLibrary;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

/** Pages anyone can read without signing in. */
@Controller
@Validated
public class PublicController {

    private final PlatformStatsService stats;
    private final WarehouseRepository warehouses;
    private final GoodsCategoryRepository goodsCategories;
    private final FacilityRepository facilities;
    private final WarehouseCardAssembler cards;
    private final UserRepository users;
    private final NotificationService notifications;
    private final HelpLibrary help;
    private final PlatformSettings settings;

    public PublicController(PlatformStatsService stats,
                            WarehouseRepository warehouses,
                            GoodsCategoryRepository goodsCategories,
                            FacilityRepository facilities,
                            WarehouseCardAssembler cards,
                            UserRepository users,
                            NotificationService notifications,
                            HelpLibrary help, PlatformSettings settings) {
        this.settings = settings;
        this.stats = stats;
        this.warehouses = warehouses;
        this.goodsCategories = goodsCategories;
        this.facilities = facilities;
        this.cards = cards;
        this.users = users;
        this.notifications = notifications;
        this.help = help;
    }

    @GetMapping("/")
    public String home(Model model) {
        model.addAttribute("stats", stats.snapshot());
        List<Warehouse> featured = warehouses.findByStatus(
                WarehouseStatus.VERIFIED,
                PageRequest.of(0, 6, Sort.by(Sort.Direction.DESC, "verifiedAt"))).getContent();
        model.addAttribute("featured",
                cards.cards(featured, CurrentUser.id().orElse(null)));
        return "public/index";
    }

    @GetMapping("/about")
    public String about() {
        return "public/about";
    }

    @GetMapping("/how-it-works")
    public String howItWorks(Model model) {
        model.addAttribute("goodsCategories", goodsCategories.findByActiveTrueOrderByNameAsc());
        return "public/how-it-works";
    }

    @GetMapping("/pricing")
    public String pricing(Model model) {
        model.addAttribute("commission", settings.commissionPercent());
        model.addAttribute("commissionText", settings.commissionText());
        return "public/pricing";
    }

    @GetMapping("/contact")
    public String contact() {
        return "public/contact";
    }

    @GetMapping("/faq")
    public String faq(Model model) {
        model.addAttribute("groups", help.byGroup());
        return "public/faq";
    }

    @GetMapping("/privacy")
    public String privacy() {
        return "public/privacy";
    }

    @GetMapping("/terms")
    public String terms() {
        return "public/terms";
    }

    /**
     * The contact form reaches administrators as in-app notifications. No email
     * is sent and none is claimed: the page says so when SMTP is not configured.
     */
    @PostMapping("/contact")
    public String submitContact(@RequestParam @NotBlank @Size(max = 160) String name,
                                @RequestParam @NotBlank @Email @Size(max = 190) String email,
                                @RequestParam @Size(max = 80) String subject,
                                @RequestParam @NotBlank @Size(max = 2000) String message,
                                RedirectAttributes redirect) {
        List<User> admins = users.findByRoleAndStatus(Role.ADMIN, UserStatus.ACTIVE);
        String title = (subject == null || subject.isBlank()) ? "Contact message" : subject;
        String body = name.trim() + " <" + email.trim() + "> wrote:\n\n" + message.trim();
        for (User admin : admins) {
            notifications.notify(admin, NotificationType.CONTACT_MESSAGE, title, body, "/notifications");
        }
        redirect.addFlashAttribute("flashOk", admins.isEmpty()
                ? "Your message is recorded. No administrator account is active to read it yet."
                : "Thank you. Your message has reached our administrators.");
        return "redirect:/contact";
    }
}
