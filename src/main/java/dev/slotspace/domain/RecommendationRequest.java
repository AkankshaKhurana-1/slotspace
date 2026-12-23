package dev.slotspace.domain;

import dev.slotspace.service.ai.ExtractionSource;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** What a signed-in customer asked the matchmaker, and the answer given, so it can be explained later. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "recommendation_requests")
public class RecommendationRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    private User customer;

    @Column(name = "raw_request", nullable = false, columnDefinition = "text")
    private String rawRequest;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String extracted;

    @Enumerated(EnumType.STRING)
    @Column(name = "extraction_source", nullable = false, length = 32)
    private ExtractionSource extractionSource = ExtractionSource.RULE_BASED;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String clarifications;

    @Column(name = "eligible_count", nullable = false)
    private int eligibleCount = 0;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @OneToMany(mappedBy = "request", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("rank ASC")
    private List<RecommendationResult> results = new ArrayList<>();
}
