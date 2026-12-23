package dev.slotspace.web.controller;

import dev.slotspace.config.SlotSpaceProperties;
import dev.slotspace.domain.User;
import dev.slotspace.domain.enums.Role;
import dev.slotspace.dto.request.RegistrationForm;
import dev.slotspace.dto.request.ResetPasswordForm;
import dev.slotspace.service.AccountService;
import dev.slotspace.service.NotificationService;
import dev.slotspace.support.ValidationException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.web.WebAttributes;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Optional;

/** Registration, sign-in and the password reset journey. */
@Controller
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final AccountService accounts;
    private final NotificationService notifications;
    private final SlotSpaceProperties properties;

    public AuthController(AccountService accounts, NotificationService notifications,
                          SlotSpaceProperties properties) {
        this.accounts = accounts;
        this.notifications = notifications;
        this.properties = properties;
    }

    // ---- sign in ------------------------------------------------------

    @GetMapping("/login")
    public String login(@RequestParam(required = false) String error,
                        @RequestParam(required = false) String registered,
                        @RequestParam(required = false) String reset,
                        @RequestParam(required = false) String ended,
                        @RequestParam(required = false) Integer wait,
                        @SessionAttribute(name = WebAttributes.AUTHENTICATION_EXCEPTION, required = false) Exception refused,
                        Model model) {
        if (error != null && refused instanceof LockedException) {
            model.addAttribute("suspendedWhy", refused.getMessage());   // the password was right
        } else if (error != null) {
            model.addAttribute("flashError", "That email and password did not match an account.");
        }
        if (wait != null && wait > 0) {
            model.addAttribute("flashError", "Too many tries. Wait " + (wait == 1 ? "a minute" : Math.clamp(wait, 2, 60) + " minutes")
                    + ", or reset your password.");
        }
        if (registered != null) {
            model.addAttribute("flashOk", "Your account is ready. Sign in to continue.");
        }
        if (ended != null) {
            model.addAttribute("flashInfo", "You were signed out here. Sign in again to carry on.");
        }
        if (reset != null) {
            model.addAttribute("flashOk", "Your password is changed. Sign in with it.");
        }
        model.addAttribute("demo", properties.getSeed().isEnabled());
        return "auth/login";
    }

    // ---- register -----------------------------------------------------

    @GetMapping("/register")
    public String registerForm(@RequestParam(required = false) String role, Model model) {
        RegistrationForm form = new RegistrationForm();
        if ("OWNER".equalsIgnoreCase(role)) {
            form.setRole(Role.OWNER);
        }
        model.addAttribute("form", form);
        return "auth/register";
    }

    @PostMapping("/register")
    public String register(@Valid @ModelAttribute("form") RegistrationForm form,
                           BindingResult binding,
                           HttpServletRequest request,
                           RedirectAttributes redirect,
                           Model model) {
        if (!form.passwordsMatch()) {
            binding.addError(new FieldError("form", "confirmPassword",
                    "The two passwords do not match"));
        }
        if (binding.hasErrors()) {
            return "auth/register";
        }
        try {
            User created = accounts.register(form, request.getRemoteAddr());
            log.info("Registered {} as {}", created.getId(), created.getRole());
        } catch (ValidationException e) {
            binding.addError(new FieldError("form", "email", e.getMessage()));
            return "auth/register";
        }
        redirect.addAttribute("registered", "1");
        return "redirect:/login";
    }

    // ---- forgot and reset ---------------------------------------------

    @GetMapping("/forgot-password")
    public String forgotForm() {
        return "auth/forgot-password";
    }

    @PostMapping("/forgot-password")
    public String forgot(@RequestParam String email,
                         HttpServletRequest request,
                         Model model) {
        Optional<String> token = accounts.beginPasswordReset(email, request.getRemoteAddr());

        // The same answer either way: whether an address has an account is not disclosed.
        model.addAttribute("submitted", true);
        model.addAttribute("emailConfigured", notifications.isEmailConfigured());

        if (token.isPresent() && !notifications.isEmailConfigured()) {
            // No SMTP: the link cannot be delivered. Whoever runs the platform can
            // read it in the log and pass it on to the person it belongs to.
            log.warn("No mail server configured. Reset link for {}: /reset-password?token={}",
                    email, token.get());
            if (properties.getAccount().isShowResetLink()) {
                model.addAttribute("devLink", "/reset-password?token=" + token.get());
            }
        }
        return "auth/forgot-password";
    }

    @GetMapping("/reset-password")
    public String resetForm(@RequestParam(required = false) String token, Model model) {
        ResetPasswordForm form = new ResetPasswordForm();
        form.setToken(token);
        model.addAttribute("form", form);
        if (token == null || token.isBlank()) {
            model.addAttribute("flashError",
                    "That link is missing its token. Ask for a new reset link.");
        }
        return "auth/reset-password";
    }

    @PostMapping("/reset-password")
    public String reset(@Valid @ModelAttribute("form") ResetPasswordForm form,
                        BindingResult binding,
                        RedirectAttributes redirect) {
        if (!form.passwordsMatch()) {
            binding.addError(new FieldError("form", "confirmPassword",
                    "The two passwords do not match"));
        }
        if (binding.hasErrors()) {
            return "auth/reset-password";
        }
        try {
            accounts.completePasswordReset(form.getToken(), form.getPassword());
        } catch (ValidationException e) {
            binding.addError(new FieldError("form", "token", e.getMessage()));
            return "auth/reset-password";
        }
        redirect.addAttribute("reset", "1");
        return "redirect:/login";
    }
}
