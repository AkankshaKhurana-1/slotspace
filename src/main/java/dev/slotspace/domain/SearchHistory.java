package dev.slotspace.domain;

import dev.slotspace.domain.enums.SearchSource;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "search_history")
public class SearchHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    private User customer;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private SearchSource source = SearchSource.MANUAL;

    @Column(name = "raw_query", columnDefinition = "text")
    private String rawQuery;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String criteria;

    @Column(name = "result_count", nullable = false)
    private int resultCount = 0;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}
