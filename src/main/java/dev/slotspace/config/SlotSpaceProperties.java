package dev.slotspace.config;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Platform configuration. Every value is environment-overridable; no secret
 * has a usable default. See .env.example for the full list.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "slotspace")
public class SlotSpaceProperties {

    private static final Logger log = LoggerFactory.getLogger(SlotSpaceProperties.class);

    private Ai ai = new Ai();
    private Scoring scoring = new Scoring();
    private Payment payment = new Payment();
    private Storage storage = new Storage();
    private Booking booking = new Booking();
    private Seed seed = new Seed();
    private Account account = new Account();
    private Admin admin = new Admin();

    @PostConstruct
    void validate() {
        BigDecimal sum = scoring.total();
        if (sum.compareTo(BigDecimal.ONE) != 0) {
            throw new IllegalStateException(
                    "slotspace.scoring weights must sum to 1.0 but sum to " + sum);
        }
        if (!ai.enabled) {
            log.warn("AI is disabled: requirement extraction uses the local rule-based fallback "
                    + "and results are labelled accordingly. Set SLOTSPACE_AI_ENABLED=true with "
                    + "SLOTSPACE_AI_API_KEY to use a language model.");
        }
        if (account.showResetLink) {
            log.warn("SLOTSPACE_SHOW_RESET_LINK is on: anyone can reset any password. For development only.");
        }
        payment.razorpay.validate();
        if (!payment.razorpay.enabled) {
            log.warn("Razorpay is switched off: bookings stop after the owner approves and nothing "
                    + "is simulated. Set SLOTSPACE_RAZORPAY_ENABLED=true with test keys to enable it.");
        } else if (payment.razorpay.webhookSecret.isBlank()) {
            log.warn("No SLOTSPACE_RAZORPAY_WEBHOOK_SECRET: webhooks are refused, and a payment whose "
                    + "browser closed early is only found by the check that runs every few minutes.");
        }
    }

    /** The first administrator. Read only while there is none. */
    @Getter
    @Setter
    public static class Admin {
        private String email = "";
        private String password = "";
    }

    @Getter
    @Setter
    public static class Ai {
        private boolean enabled = false;
        private int requestTimeoutSeconds = 30;
    }

    /** Recommendation weights. Documented in ARCHITECTURE.md; must sum to 1.0. */
    @Getter
    @Setter
    public static class Scoring {
        private BigDecimal locationWeight = new BigDecimal("0.25");
        private BigDecimal areaWeight = new BigDecimal("0.25");
        private BigDecimal budgetWeight = new BigDecimal("0.20");
        private BigDecimal goodsWeight = new BigDecimal("0.15");
        private BigDecimal facilitiesWeight = new BigDecimal("0.10");
        private BigDecimal ratingWeight = new BigDecimal("0.05");

        public BigDecimal total() {
            return locationWeight.add(areaWeight).add(budgetWeight)
                    .add(goodsWeight).add(facilitiesWeight).add(ratingWeight)
                    .setScale(4, RoundingMode.HALF_UP).stripTrailingZeros();
        }
    }

    @Getter
    @Setter
    public static class Payment {
        private Razorpay razorpay = new Razorpay();

        @Getter
        @Setter
        public static class Razorpay {
            private boolean enabled = false;
            private String keyId = "";
            private String keySecret = "";
            private String webhookSecret = "";
            private boolean testMode = true;

            /** Changed only to test against a stand-in. */
            private String apiUrl = "https://api.razorpay.com";

            public boolean isConfigured() {
                return enabled && !keyId.isBlank() && !keySecret.isBlank();
            }

            /** Refuses half a configuration, and above all an unintended live key. */
            void validate() {
                if (!enabled) {
                    return;
                }
                if (!isConfigured()) {
                    throw new IllegalStateException("SLOTSPACE_RAZORPAY_ENABLED=true needs "
                            + "SLOTSPACE_RAZORPAY_KEY_ID and SLOTSPACE_RAZORPAY_KEY_SECRET.");
                }
                if (!keyId.startsWith(testMode ? "rzp_test_" : "rzp_live_")) {
                    throw new IllegalStateException(testMode
                            ? "Payments are in test mode but the Razorpay key is not a test key. "
                              + "Use an rzp_test_ key, or set SLOTSPACE_RAZORPAY_TEST_MODE=false to take real money."
                            : "SLOTSPACE_RAZORPAY_TEST_MODE=false needs an rzp_live_ key.");
                }
            }
        }
    }

    @Getter
    @Setter
    public static class Storage {
        /** local | s3 */
        private String provider = "local";
        private String localPath = "./storage";
        private S3 s3 = new S3();

        @Getter
        @Setter
        public static class S3 {
            private String bucket = "";
            private String region = "";
            /** Only for S3-compatible services other than AWS. */
            private String endpoint = "";
            private String accessKey = "";
            private String secretKey = "";
        }
    }

    @Getter
    @Setter
    public static class Booking {
        private int cancellationFreeHours = 48;
        private int maxBookingDays = 730;
        private int paymentWindowHours = 48;
    }

    @Getter
    @Setter
    public static class Account {
        /** Where this installation is reached, for links in emails. */
        private String publicUrl = "http://localhost:8080";
        private String mailFrom = "no-reply@localhost";

        /**
         * Shows a password reset link on the page that asked for it, for trying the
         * platform without a mail server. Anyone could then open any account.
         */
        private boolean showResetLink = false;
    }

    @Getter
    @Setter
    public static class Seed {
        private boolean enabled = true;
    }
}
