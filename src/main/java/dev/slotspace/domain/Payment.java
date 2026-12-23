package dev.slotspace.domain;

import dev.slotspace.domain.enums.PaymentStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/** No card data is ever stored; only provider references and status. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "payments")
public class Payment extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "booking_id", nullable = false)
    private Booking booking;

    @Column(nullable = false, length = 32)
    private String provider = "RAZORPAY";

    @Column(name = "provider_order_id", length = 128)
    private String providerOrderId;

    @Column(name = "provider_payment_id", length = 128)
    private String providerPaymentId;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 8)
    private String currency = "INR";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private PaymentStatus status = PaymentStatus.CREATED;

    @Column(name = "test_mode", nullable = false)
    private boolean testMode = true;

    /** True only after the server verified the provider's HMAC signature. */
    @Column(name = "signature_verified", nullable = false)
    private boolean signatureVerified = false;

    @Column(name = "paid_at")
    private Instant paidAt;

    /** The last attempt that failed. The order can still be paid. */
    @Column(name = "failure_reason", length = 512)
    private String failureReason;
}
