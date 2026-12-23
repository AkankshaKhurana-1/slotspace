package dev.slotspace.domain;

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
@Table(name = "warehouse_media")
public class WarehouseMedia {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "warehouse_id", nullable = false)
    private Warehouse warehouse;

    @Column(name = "storage_key", nullable = false, length = 512)
    private String storageKey;

    @Column(name = "public_url", nullable = false, length = 1024)
    private String publicUrl;

    @Column(name = "media_type", nullable = false, length = 32)
    private String mediaType = "IMAGE";

    @Column(length = 255)
    private String caption;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder = 0;

    @Column(name = "primary_image", nullable = false)
    private boolean primaryImage = false;

    /** SHA-256 of the uploaded bytes; duplicates across listings are flagged for human review. */
    @Column(name = "content_hash", length = 128)
    private String contentHash;

    /** Customers see a photo only once an administrator has. */
    @Column(nullable = false)
    private boolean approved = false;

    /** What the camera claimed. For the owner and administrators only. */
    @Column(name = "captured_lat", precision = 10, scale = 7)
    private BigDecimal capturedLat;

    @Column(name = "captured_lng", precision = 10, scale = 7)
    private BigDecimal capturedLng;

    @Column(name = "captured_at")
    private Instant capturedAt;

    public String getThumbUrl() {
        return publicUrl.replaceFirst("\\.jpg$", "-s.jpg");
    }

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();
}
