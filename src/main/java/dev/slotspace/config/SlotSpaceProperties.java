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
        if (!payment.razorpay.enabled) {
            log.warn("Razorpay is disabled: bookings stop at PAYMENT_PENDING and no payment is "
                    + "simulated. Set SLOTSPACE_RAZORPAY_ENABLED=true with test keys to enable it.");
        }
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

            public boolean isConfigured() {
                return enabled && !keyId.isBlank() && !keySecret.isBlank();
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
    }

    @Getter
    @Setter
    public static class Seed {
        private boolean enabled = true;
    }
}
