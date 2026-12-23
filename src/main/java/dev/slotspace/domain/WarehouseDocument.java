package dev.slotspace.domain;

import dev.slotspace.domain.enums.DocumentReviewStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Private verification evidence (ownership papers, utility bills, photographs).
 * Served only to the owning user and administrators, never from the public
 * media path. Treated as supporting evidence, not proof of property identity.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "warehouse_documents")
public class WarehouseDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "warehouse_id", nullable = false)
    private Warehouse warehouse;

    @Column(name = "document_type", nullable = false, length = 64)
    private String documentType;

    @Column(name = "storage_key", nullable = false, length = 512)
    private String storageKey;

    @Column(name = "original_name", length = 255)
    private String originalName;

    @Column(name = "content_type", length = 128)
    private String contentType;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    @Enumerated(EnumType.STRING)
    @Column(name = "review_status", nullable = false, length = 32)
    private DocumentReviewStatus reviewStatus = DocumentReviewStatus.PENDING;

    @Column(name = "review_notes", columnDefinition = "text")
    private String reviewNotes;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}
