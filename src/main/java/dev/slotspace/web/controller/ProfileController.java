package dev.slotspace.web.controller;

import dev.slotspace.domain.User;
import dev.slotspace.dto.request.ChangePasswordForm;
import dev.slotspace.dto.request.ProfileForm;
import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.security.SignedInSessions;
import dev.slotspace.service.AccountService;
import dev.slotspace.service.AccountService.Profile;
import dev.slotspace.support.ValidationException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** The signed-in person's own account, whatever their role. */
@Controller
@RequestMapping("/profile")
public class ProfileController {

    private final AccountService accounts;
    private final SignedInSessions sessions;
    private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

    public ProfileController(AccountService accounts, SignedInSessions sessions) {
        this.accounts = accounts;
        this.sessions = sessions;
    }

    /** Nothing else may be bound: a role or an email in the request is ignored. */
    @InitBinder("form")
    void detailFields(WebDataBinder binder) {
        binder.setAllowedFields("fullName", "phone", "companyName", "gstNumber", "contactAddress");
    }

    @InitBinder("pass")
    void passwordFields(WebDataBinder binder) {
        binder.setAllowedFields("current", "password", "confirmPassword");
    }

    @GetMapping
    public String page(HttpServletRequest request, Model model) {
        return show(request, model);
    }

    @PostMapping
    public String save(@Valid @ModelAttribute("form") ProfileForm form, BindingResult binding,
                       HttpServletRequest request, HttpServletResponse response, Model model,
                       RedirectAttributes redirect) {
        if (binding.hasErrors()) {
            return show(request, model);
        }
        refresh(accounts.updateProfile(me().getId(), form), request, response);
        redirect.addFlashAttribute("flashOk", "Your details are saved.");
        return "redirect:/profile";
    }

    @PostMapping("/password")
    public String password(@Valid @ModelAttribute("pass") ChangePasswordForm pass, BindingResult binding,
                           HttpServletRequest request, Model model, RedirectAttributes redirect) {
        if (!binding.hasFieldErrors("confirmPassword") && !pass.passwordsMatch()) {
            binding.rejectValue("confirmPassword", "mismatch", "The two new passwords do not match");
        }
        if (!binding.hasErrors()) {
            try {
                int ended = accounts.changePassword(me().getId(), pass.getCurrent(), pass.getPassword(),
                        request.changeSessionId());
                redirect.addFlashAttribute("flashOk", "Your password is changed." + signedOut(ended));
                return "redirect:/profile";
            } catch (ValidationException e) {
                binding.rejectValue(e.getMessage().startsWith("Choose") ? "password" : "current", "refused",
                        e.getMessage());
            }
        }
        return show(request, model);
    }

    @PostMapping("/sign-out-others")
    public String signOutOthers(HttpServletRequest request, RedirectAttributes redirect) {
        int ended = sessions.signOut(me().getId(), request.getSession().getId());
        redirect.addFlashAttribute("flashOk", ended == 0 ? "You were not signed in anywhere else."
                : signedOut(ended).trim());
        return "redirect:/profile";
    }

    private static String signedOut(int ended) {
        return ended == 0 ? "" : " You are signed out in " + ended + (ended == 1 ? " other place." : " other places.");
    }

    private String show(HttpServletRequest request, Model model) {
        Profile p = accounts.profile(me().getId());
        model.addAttribute("p", p);
        if (!model.containsAttribute("form")) {
            ProfileForm form = new ProfileForm();
            form.setFullName(p.fullName());
            form.setPhone(p.phone());
            form.setCompanyName(p.companyName());
            form.setGstNumber(p.gstNumber());
            form.setContactAddress(p.contactAddress());
            model.addAttribute("form", form);
        }
        if (!model.containsAttribute("pass")) {
            model.addAttribute("pass", new ChangePasswordForm());
        }
        model.addAttribute("elsewhere", sessions.elsewhere(p.id(), request.getSession().getId()));
        return "account/profile";
    }

    /** The name in the header is read from the session, so the session has to learn the new one. */
    private void refresh(User user, HttpServletRequest request, HttpServletResponse response) {
        AppUser now = new AppUser(user);
        var auth = UsernamePasswordAuthenticationToken.authenticated(now, null, now.getAuthorities());
        auth.setDetails(SecurityContextHolder.getContext().getAuthentication().getDetails());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
    }

    private static AppUser me() {
        return CurrentUser.get().orElseThrow(() -> new ValidationException("Sign in to see your profile."));
    }
}
