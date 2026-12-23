package dev.slotspace.domain;

import dev.slotspace.domain.enums.RefundCause;
import dev.slotspace.domain.enums.RefundStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "refunds")
public class Refund extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false)
    private Payment payment;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private RefundStatus status = RefundStatus.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private RefundCause cause = RefundCause.CANCELLATION;

    @Column(name = "provider_refund_id", length = 128)
    private String providerRefundId;

    @Column(name = "processed_at")
    private Instant processedAt;

    @Column(name = "attempted_at")
    private Instant attemptedAt;

    @Column(length = 512)
    private String reason;
}
