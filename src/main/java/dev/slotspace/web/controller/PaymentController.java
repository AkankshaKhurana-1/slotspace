package dev.slotspace.web.controller;

import dev.slotspace.security.AppUser;
import dev.slotspace.security.CurrentUser;
import dev.slotspace.service.payment.GatewayException;
import dev.slotspace.service.payment.PaymentService;
import dev.slotspace.support.AccessDeniedDomainException;
import dev.slotspace.support.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Map;

/** A customer paying for a booking, and what they have paid so far. */
@Controller
@RequestMapping("/payments")
public class PaymentController {

    private static final Logger log = LoggerFactory.getLogger(PaymentController.class);

    private final PaymentService payments;

    public PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @GetMapping
    public String list(Model model) {
        model.addAttribute("lines", payments.paidBy(me()));
        return "payment/list";
    }

    @GetMapping("/{reference}")
    public String page(@PathVariable String reference, Model model) {
        model.addAttribute("p", payments.page(reference, me()));
        return "payment/pay";
    }

    /** Called by the pay button, just before the provider's own window opens. */
    @PostMapping("/{reference}/order")
    public ResponseEntity<?> order(@PathVariable String reference) {
        try {
            return ResponseEntity.ok(payments.start(reference, me()));
        } catch (ValidationException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        } catch (GatewayException e) {
            log.error("Could not open an order for {}", reference, e);
            return ResponseEntity.status(502).body(Map.of("message",
                    "The payment provider is not answering. Nothing was charged. Please try again shortly."));
        }
    }

    @PostMapping("/{reference}/finish")
    public String finish(@PathVariable String reference,
                         @RequestParam("razorpay_order_id") String orderId,
                         @RequestParam("razorpay_payment_id") String paymentId,
                         @RequestParam("razorpay_signature") String signature,
                         RedirectAttributes redirect) {
        try {
            switch (payments.finish(reference, me(), orderId, paymentId, signature)) {
                case CONFIRMED -> redirect.addFlashAttribute("flashOk", "Payment received. Your booking is confirmed.");
                case WAITING -> redirect.addFlashAttribute("flashInfo", "Your payment is being confirmed. "
                        + "This page will show it within a few minutes; please do not pay again.");
                case REFUNDING -> redirect.addFlashAttribute("flashInfo", "This booking closed before the payment "
                        + "arrived. Anything you paid is being refunded in full.");
            }
        } catch (ValidationException e) {
            redirect.addFlashAttribute("flashError", e.getMessage());
        }
        return "redirect:/bookings/" + reference;
    }

    private static Long me() {
        return CurrentUser.get().map(AppUser::getId).orElseThrow(
                () -> new AccessDeniedDomainException("Sign in to pay for a booking."));
    }
}
