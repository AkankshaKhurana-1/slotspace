package dev.slotspace.service.review;

import dev.slotspace.domain.enums.DocumentReviewStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Everything the review page shows. No entity reaches the template. */
public record ListingReview(
        Long id, String slug, String name, String description, String type,
        String status, String statusLabel, String tone,
        String address, String city, String state, String pincode,
        BigDecimal latitude, BigDecimal longitude, boolean locationConfirmed,
        BigDecimal totalAreaSqft, BigDecimal usableAreaSqft,
        List<String> facilities, List<String> goods,
        Long ownerId, String ownerName, String ownerCompany, String ownerEmail, String ownerPhone, String gstNumber,
        List<Zone> zones, List<Check> checks,
        List<Photo> photos, List<Document> documents, long liveBookings,
        List<Event> history, List<ReviewDecision> decisions,
        /** Sent back with the decision, to prove what was read is what is decided on. */
        String fingerprint) {

    public record Zone(String code, String name, BigDecimal lengthFt, BigDecimal widthFt,
                       BigDecimal heightFt, BigDecimal usableAreaSqft, int floor,
                       BigDecimal pricePerSqftMonth, boolean active,
                       boolean temperatureControlled, boolean humidityControlled,
                       List<String> goods) {}

    /** @param origin what the camera claimed, in words; never proof */
    public record Photo(Long id, String url, String thumbUrl, String caption, boolean approved, String origin) {}

    public record Document(Long id, String type, String name, long kilobytes, Instant addedAt,
                           DocumentReviewStatus status, String note) {}

    /** Something the system could compare. A pass is never proof the claim is true. */
    public record Check(boolean ok, boolean blocking, String text) {}

    public record Event(Instant when, String who, String what, String note) {}

    public record Row(Long id, String name, String place, String owner, String statusLabel,
                      String tone, int zoneCount, Instant changedAt) {}

    public record Queue(List<Row> rows, int page, int pageCount, List<Tab> tabs) {}

    public record Tab(String href, String label, long count, boolean active) {}

    public boolean canApprove() {
        return decisions.contains(ReviewDecision.APPROVE)
                && checks.stream().noneMatch(c -> c.blocking() && !c.ok());
    }
}
