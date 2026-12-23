package dev.slotspace.domain;

import dev.slotspace.domain.enums.ReviewStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** One review per completed booking: eligibility is enforced in the service and by a unique key. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "reviews")
public class Review extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "booking_id", nullable = false, unique = true)
    private Booking booking;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "warehouse_id", nullable = false)
    private Warehouse warehouse;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "customer_id", nullable = false)
    private User customer;

    @Column(nullable = false)
    private short rating;

    @Column(length = 190)
    private String title;

    @Column(columnDefinition = "text")
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ReviewStatus status = ReviewStatus.PUBLISHED;

    @Column(name = "owner_response", columnDefinition = "text")
    private String ownerResponse;

    @Column(name = "owner_responded_at")
    private Instant ownerRespondedAt;

    /** Set while an administrator has yet to look at a report. The review stays up meanwhile. */
    @Column(name = "reported_at")
    private Instant reportedAt;

    @Column(name = "report_reason", length = 500)
    private String reportReason;

    @Column(name = "moderation_note", length = 500)
    private String moderationNote;
}
