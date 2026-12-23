package dev.slotspace.web.controller;

import dev.slotspace.domain.enums.Role;
import dev.slotspace.domain.enums.UserStatus;
import dev.slotspace.dto.request.ChangeEmailForm;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.AdminUserService;
import dev.slotspace.support.AccessDeniedDomainException;
import dev.slotspace.support.ValidationException;
import jakarta.validation.Valid;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import java.util.function.Supplier;

/** Accounts, for administrators. */
@Controller
@RequestMapping("/admin/users")
public class AdminUserController {

    private final AdminUserService users;

    public AdminUserController(AdminUserService users) {
        this.users = users;
    }

    @GetMapping
    public String list(@RequestParam(defaultValue = "") String q, @RequestParam(required = false) Role role,
                       @RequestParam(required = false) UserStatus status,
                       @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("found", users.search(q, role, status, Math.min(Math.max(0, page), 10_000)));
        model.addAttribute("q", q);
        model.addAttribute("role", role);
        model.addAttribute("status", status);
        model.addAttribute("roles", Role.values());
        model.addAttribute("statuses", List.of(UserStatus.ACTIVE, UserStatus.SUSPENDED));
        return "admin/users";
    }

    @GetMapping("/{id}")
    public String account(@PathVariable Long id, Model model) {
        model.addAttribute("a", users.account(id, me()));
        return "admin/user";
    }

    @PostMapping("/{id}/suspend")
    public String suspend(@PathVariable Long id, @RequestParam(defaultValue = "") String note, RedirectAttributes redirect) {
        return attempt(id, "draftNote", note, redirect, () -> {
            AdminUserService.Suspended s = users.suspend(id, note, me());
            return "Account suspended and signed out."
                    + (s.listings() == 0 ? "" : " " + count(s.listings(), "listing") + " taken down.")
                    + (s.withdrawn() == 0 ? "" : " " + count(s.withdrawn(), "unpaid request") + " withdrawn.")
                    + (s.confirmed() == 0 ? "" : " " + count(s.confirmed(), "paid booking")
                            + " still standing: decide what happens to " + (s.confirmed() == 1 ? "it" : "each") + " below.");
        });
    }

    @PostMapping("/{id}/reactivate")
    public String reactivate(@PathVariable Long id, @RequestParam(defaultValue = "") String note, RedirectAttributes redirect) {
        return attempt(id, "draftNote", note, redirect, () -> {
            int back = users.reactivate(id, note, me());
            return "Account reactivated." + (back == 0 ? "" : " " + count(back, "listing") + " back in the review queue.");
        });
    }

    @PostMapping("/{id}/email")
    public String email(@PathVariable Long id, @Valid @ModelAttribute("form") ChangeEmailForm form,
                        BindingResult binding, RedirectAttributes redirect) {
        return attempt(id, "draftEmail", form.getEmail(), redirect, () -> {
            if (binding.hasErrors()) {
                throw new ValidationException(binding.getAllErrors().get(0).getDefaultMessage());
            }
            return "They now sign in with " + users.changeEmail(id, form.getEmail(), form.getPassword(), me())
                    + ". Their password is the same.";
        });
    }

    @PostMapping("/{id}/sign-out")
    public String signOut(@PathVariable Long id, RedirectAttributes redirect) {
        return attempt(id, "draftNote", null, redirect, () -> {
            int ended = users.signOutEverywhere(id, me());
            return ended == 0 ? "They were not signed in anywhere." : "Signed out in " + count(ended, "place") + ".";
        });
    }

    /** @param draft what was typed, given back when it is refused */
    private static String attempt(Long id, String field, String draft, RedirectAttributes redirect,
                                  Supplier<String> action) {
        try {
            redirect.addFlashAttribute("flashOk", action.get());
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
            redirect.addFlashAttribute(field, draft);
        }
        return "redirect:/admin/users/" + id;
    }

    private static String count(int n, String thing) {
        return n + " " + thing + (n == 1 ? "" : "s");
    }

    private static Long me() {
        return CurrentUser.get().map(AppUser::getId).orElseThrow(
                () -> new AccessDeniedDomainException("Sign in as an administrator."));
    }
}
