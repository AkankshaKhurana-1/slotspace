package dev.slotspace.service.payment;

import dev.slotspace.config.SlotSpaceProperties;
import org.springframework.stereotype.Component;

/** Whether money can move here, in words every page can show. Named for use in templates. */
@Component("paymentMode")
public class PaymentMode {

    private final SlotSpaceProperties.Payment.Razorpay settings;

    public PaymentMode(SlotSpaceProperties properties) {
        this.settings = properties.getPayment().getRazorpay();
    }

    public boolean isOn() {
        return settings.isConfigured();
    }

    public boolean isTest() {
        return settings.isTestMode();
    }

    /** Deadlines are shown in Indian time wherever the server runs. */
    public java.time.ZoneId zone() {
        return java.time.ZoneId.of("Asia/Kolkata");
    }

    public String notice() {
        if (!isOn()) {
            return "Payments are switched off on this installation. Nothing can be charged.";
        }
        return isTest() ? "Payments run in test mode. No real money moves."
                : "Payments are processed by Razorpay.";
    }
}
