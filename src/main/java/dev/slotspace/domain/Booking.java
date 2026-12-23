package dev.slotspace.domain;

import dev.slotspace.domain.enums.BookingStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "bookings")
public class Booking extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 32)
    private String reference;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    private User customer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "warehouse_id", nullable = false)
    private Warehouse warehouse;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "zone_id", nullable = false)
    private WarehouseZone zone;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "goods_category_id")
    private GoodsCategory goodsCategory;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    /** Inclusive last day of occupancy. */
    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Column(name = "area_sqft", nullable = false, precision = 10, scale = 2)
    private BigDecimal areaSqft;

    @Column(name = "goods_description", length = 512)
    private String goodsDescription;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private BookingStatus status = BookingStatus.REQUESTED;

    @Column(name = "price_total", nullable = false, precision = 12, scale = 2)
    private BigDecimal priceTotal;

    @Column(nullable = false, length = 8)
    private String currency = "INR";

    @Column(name = "owner_decision_at")
    private Instant ownerDecisionAt;

    /** When an unpaid approval lapses. Null until payments are possible at all. */
    @Column(name = "pay_by")
    private Instant payBy;

    /** Decided at the moment of cancelling, from the published terms. */
    @Column(name = "full_refund_due", nullable = false)
    private boolean fullRefundDue = false;

    /** As it was when the request was made. Null on bookings older than the setting. */
    @Column(name = "free_cancel_hours")
    private Integer freeCancelHours;

    /** What SlotSpace takes from the owner's share, as it was when the owner accepted. */
    @Column(name = "commission_percent", precision = 5, scale = 2)
    private BigDecimal commissionPercent;

    @Column(name = "owner_decision_note", length = 512)
    private String ownerDecisionNote;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancellation_reason", length = 512)
    private String cancellationReason;

    /** Inclusive day count, so a single-day booking is 1 day. */
    public long days() {
        return ChronoUnit.DAYS.between(startDate, endDate) + 1;
    }

    public boolean holdsZone() {
        return status.holdsZone();
    }

    public boolean isCancellable() {
        return status == BookingStatus.REQUESTED
                || status == BookingStatus.OWNER_APPROVED
                || status == BookingStatus.PAYMENT_PENDING
                || status == BookingStatus.CONFIRMED;
    }
}
