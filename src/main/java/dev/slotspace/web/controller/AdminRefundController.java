package dev.slotspace.web.controller;

import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.payment.PaymentService;
import dev.slotspace.support.AccessDeniedDomainException;
import dev.slotspace.support.ValidationException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;

/** Cancelled bookings whose money has to be decided on, and refunds that got stuck. */
@Controller
@RequestMapping("/admin/refunds")
public class AdminRefundController {

    private final PaymentService payments;

    public AdminRefundController(PaymentService payments) {
        this.payments = payments;
    }

    @GetMapping
    public String page(Model model) {
        model.addAttribute("cases", payments.refundCases());
        model.addAttribute("unfinished", payments.unfinishedRefunds());
        return "admin/refunds";
    }

    @PostMapping("/{bookingId}")
    public String decide(@PathVariable Long bookingId, @RequestParam BigDecimal amount,
                         @RequestParam(defaultValue = "") String note, RedirectAttributes redirect) {
        return attempt(redirect, amount.signum() == 0 ? "Closed without a refund. The customer has been told."
                : "Refund recorded and sent to the payment provider.",
                () -> payments.decideRefund(bookingId, amount, note, me()));
    }

    @PostMapping("/retry/{refundId}")
    public String retry(@PathVariable Long refundId, RedirectAttributes redirect) {
        return attempt(redirect, "Tried again. The list below shows whether it went through.",
                () -> payments.retryRefund(refundId, me()));
    }

    private String attempt(RedirectAttributes redirect, String done, Runnable action) {
        try {
            action.run();
            redirect.addFlashAttribute("flashOk", done);
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
        }
        return "redirect:/admin/refunds";
    }

    private static Long me() {
        return CurrentUser.get().map(AppUser::getId).orElseThrow(
                () -> new AccessDeniedDomainException("Sign in as an administrator."));
    }
}
