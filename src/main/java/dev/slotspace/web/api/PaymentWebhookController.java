package dev.slotspace.web.api;

import dev.slotspace.service.payment.PaymentService;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;

/**
 * Where Razorpay reports what happened. Open to the internet, so nothing in the
 * body is looked at until its signature has been checked over the exact bytes.
 */
@Hidden
@RestController
public class PaymentWebhookController {

    private static final Logger log = LoggerFactory.getLogger(PaymentWebhookController.class);
    private static final int MAX_BODY = 256 * 1024;

    private final PaymentService payments;

    public PaymentWebhookController(PaymentService payments) {
        this.payments = payments;
    }

    /** Any answer but 2xx makes the provider send it again, which is what a failure on our side needs. */
    @PostMapping("/api/payments/webhook/razorpay")
    public ResponseEntity<Void> receive(HttpServletRequest request,
                                        @RequestHeader(value = "X-Razorpay-Signature", required = false)
                                        String signature) throws IOException {
        byte[] body = request.getInputStream().readNBytes(MAX_BODY + 1);
        if (body.length > MAX_BODY) {
            return ResponseEntity.status(413).build();
        }
        if (!payments.webhook(body, signature)) {
            log.warn("Refused a webhook without a valid signature");
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok().build();
    }
}
