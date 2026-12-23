package dev.slotspace.service.review;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.slotspace.domain.AuditLog;
import dev.slotspace.domain.Facility;
import dev.slotspace.domain.GoodsCategory;
import dev.slotspace.domain.OwnerProfile;
import dev.slotspace.domain.User;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.LocationPrecision;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.repository.AuditLogRepository;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.OwnerProfileRepository;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.repository.WarehouseDocumentRepository;
import dev.slotspace.repository.WarehouseMediaRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.repository.WarehouseZoneRepository;
import dev.slotspace.service.AuditService;
import dev.slotspace.service.NotificationService;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.ValidationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The administrator's side of verification.
 *
 * <p>The platform cannot prove a building exists. What it can do is put the
 * claims, and anything about them that does not add up, in front of a person;
 * make that person write down what they relied on; and keep the record.
 */
@Service
@PreAuthorize("hasRole('ADMIN')")
public class ListingReviewService {

    static final int MIN_NOTE = 10;
    static final int MAX_NOTE = 900;
    private static final int PAGE_SIZE = 25;

    private final WarehouseRepository warehouses;
    private final WarehouseZoneRepository zones;
    private final WarehouseDocumentRepository documents;
    private final WarehouseMediaRepository media;
    private final BookingRepository bookings;
    private final OwnerProfileRepository profiles;
    private final UserRepository users;
    private final AuditLogRepository auditLogs;
    private final AuditService audit;
    private final NotificationService notifications;
    private final ObjectMapper json;

    public ListingReviewService(WarehouseRepository warehouses, WarehouseZoneRepository zones,
                                WarehouseDocumentRepository documents, WarehouseMediaRepository media,
                                BookingRepository bookings, OwnerProfileRepository profiles,
                                UserRepository users, AuditLogRepository auditLogs,
                                AuditService audit, NotificationService notifications,
                                ObjectMapper json) {
        this.warehouses = warehouses;
        this.zones = zones;
        this.documents = documents;
        this.media = media;
        this.bookings = bookings;
        this.profiles = profiles;
        this.users = users;
        this.auditLogs = auditLogs;
        this.audit = audit;
        this.notifications = notifications;
        this.json = json;
    }

    // ---- reading --------------------------------------------------------

    /** Longest-waiting first, so nobody is overtaken in the queue. */
    @Transactional(readOnly = true)
    public ListingReview.Queue queue(WarehouseStatus status, int page) {
        Page<Warehouse> found = warehouses.findByStatus(status,
                PageRequest.of(Math.max(0, page), PAGE_SIZE, Sort.by("updatedAt", "id")));

        List<ListingReview.Row> rows = found.getContent().stream()
                .map(w -> new ListingReview.Row(w.getId(), w.getName(), w.shortLocation(),
                        company(w.getOwner()), w.getStatus().label(), w.getStatus().tone(),
                        zones.findByWarehouseIdOrderByCodeAsc(w.getId()).size(), w.getUpdatedAt()))
                .toList();

        List<ListingReview.Tab> tabs = Stream.of(WarehouseStatus.PENDING_VERIFICATION,
                        WarehouseStatus.CHANGES_REQUESTED, WarehouseStatus.VERIFIED,
                        WarehouseStatus.SUSPENDED, WarehouseStatus.REJECTED)
                .map(s -> new ListingReview.Tab(s.name(), s.label(),
                        warehouses.countByStatus(s), s == status))
                .toList();
        return new ListingReview.Queue(rows, found.getNumber(), found.getTotalPages(), tabs);
    }

    @Transactional(readOnly = true)
    public ListingReview review(Long warehouseId) {
        Warehouse w = warehouses.findById(warehouseId)
                .orElseThrow(() -> new NotFoundException("Warehouse", warehouseId));
        List<WarehouseZone> zs = zones.findByWarehouseIdOrderByCodeAsc(warehouseId);
        User owner = w.getOwner();
        Optional<OwnerProfile> profile = profiles.findByUserId(owner.getId());

        return new ListingReview(
                w.getId(), w.getSlug(), w.getName(), w.getDescription(),
                readable(w.getWarehouseType().name()),
                w.getStatus().name(), w.getStatus().label(), w.getStatus().tone(),
                Stream.of(w.getAddressLine1(), w.getAddressLine2(), w.getLocality())
                        .filter(v -> v != null && !v.isBlank()).collect(Collectors.joining(", ")),
                w.getCity(), w.getState(), w.getPincode(),
                w.getLatitude(), w.getLongitude(),
                w.getLocationPrecision() == LocationPrecision.VERIFIED,
                w.getTotalAreaSqft(), w.getUsableAreaSqft(),
                w.getFacilities().stream().map(Facility::getName).sorted().toList(),
                w.getSupportedGoods().stream().map(GoodsCategory::getName).sorted().toList(),
                owner.getFullName(), profile.map(OwnerProfile::getCompanyName).orElse(null),
                owner.getEmail(), owner.getPhone(),
                profile.map(OwnerProfile::getGstNumber).orElse(null),
                zs.stream().map(ListingReviewService::zone).toList(),
                checks(w, zs),
                documents.findByWarehouseId(warehouseId).size(),
                media.findByWarehouseIdOrderBySortOrderAsc(warehouseId).size(),
                bookings.countLiveForWarehouse(warehouseId, BookingStatus.HOLDING_STATUSES),
                history(warehouseId),
                ReviewDecision.availableFrom(w.getStatus()),
                ListingFacts.of(w, zs));
    }

    // ---- deciding -------------------------------------------------------

    /**
     * Records one decision. The row is locked, so of two administrators deciding
     * at once the second sees the first's result; and the fingerprint must match,
     * so nobody approves an edit they never saw.
     *
     * @param note            what the administrator relied on, or what the owner must do
     * @param confirmLocation the map position was checked against evidence, not just looked at
     * @param fingerprint     {@link ListingReview#fingerprint()} from the page they read
     */
    @Transactional
    public ReviewDecision decide(Long warehouseId, ReviewDecision decision, String note,
                                 boolean confirmLocation, String fingerprint, Long adminId) {
        String said = note == null ? "" : note.trim();
        if (said.length() < MIN_NOTE) {
            throw new ValidationException(decision.noteGoesToOwner()
                    ? "Say why, in at least " + MIN_NOTE + " characters. The owner will read it."
                    : "Say what you checked, in at least " + MIN_NOTE + " characters. It goes on the record.");
        }
        if (said.length() > MAX_NOTE) {
            throw new ValidationException("Keep the note under " + MAX_NOTE + " characters.");
        }

        Warehouse w = warehouses.lockById(warehouseId)
                .orElseThrow(() -> new NotFoundException("Warehouse", warehouseId));
        WarehouseStatus before = w.getStatus();
        if (!decision.allowedFrom(before)) {
            throw new ValidationException("This listing is now \"" + before.label()
                    + "\", so it can no longer be decided that way.");
        }
        List<WarehouseZone> zs = zones.findByWarehouseIdOrderByCodeAsc(warehouseId);
        if (!ListingFacts.of(w, zs).equals(fingerprint)) {
            throw new ValidationException("The owner changed this listing after you opened it. "
                    + "Nothing was decided: read it again first.");
        }

        if (decision == ReviewDecision.APPROVE) {
            checks(w, zs).stream().filter(c -> c.blocking() && !c.ok()).findFirst()
                    .ifPresent(c -> { throw new ValidationException("Not approved. " + c.text()); });
            w.setLocationPrecision(confirmLocation
                    ? LocationPrecision.VERIFIED : LocationPrecision.APPROXIMATE);
            w.setVerifiedAt(Instant.now());
            w.setVerifiedBy(users.getReferenceById(adminId));
        }
        w.setStatus(decision.to());
        w.setVerificationNotes(said);

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("from", before.name());
        details.put("to", decision.to().name());
        details.put("note", said);
        if (decision == ReviewDecision.APPROVE) {
            details.put("locationConfirmed", confirmLocation);
        }
        audit.recordWithin(adminId, "WAREHOUSE_" + decision.name(), "Warehouse", warehouseId, details);

        notifications.notify(w.getOwner(), decision.notification(),
                w.getName() + " " + decision.outcome(),
                decision.noteGoesToOwner() ? said : "Customers can now find and book it.",
                "/owner/warehouses/" + warehouseId + "/zones");
        return decision;
    }

    // ---- what the system can compare for itself ---------------------------

    private List<ListingReview.Check> checks(Warehouse w, List<WarehouseZone> zs) {
        List<ListingReview.Check> out = new ArrayList<>();
        List<WarehouseZone> active = zs.stream()
                .filter(z -> z.getStatus() == ZoneStatus.ACTIVE).toList();

        out.add(active.isEmpty()
                ? new ListingReview.Check(false, true, "No zone is on offer, so there is nothing to book.")
                : new ListingReview.Check(true, true, "Has " + active.size()
                        + (active.size() == 1 ? " zone" : " zones") + " on offer."));
        out.add(w.hasCoordinates()
                ? new ListingReview.Check(true, true, "Has a map position.")
                : new ListingReview.Check(false, true, "No map position is set."));

        BigDecimal zoned = zs.stream().map(WarehouseZone::getUsableAreaSqft)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        out.add(new ListingReview.Check(zoned.compareTo(w.getUsableAreaSqft()) <= 0, false,
                "Zones add up to " + plain(zoned) + " sq ft of the " + plain(w.getUsableAreaSqft())
                + " sq ft claimed as usable."));

        List<String> overlaps = overlaps(zs);
        out.add(overlaps.isEmpty()
                ? new ListingReview.Check(true, false, "No zones overlap on the floor plan.")
                : new ListingReview.Check(false, false,
                        "Zones overlap on the floor plan: " + String.join("; ", overlaps) + "."));

        List<String> unservable = unservable(w, active);
        out.add(unservable.isEmpty()
                ? new ListingReview.Check(true, false, "Every category of goods has a zone equipped for it.")
                : new ListingReview.Check(false, false,
                        "Accepts goods no zone is equipped for: " + String.join(", ", unservable) + "."));

        List<String> twins = warehouses.findPossibleDuplicates(w.getId(), w.getAddressLine1(),
                w.getPincode(), w.getLatitude(), w.getLongitude());
        out.add(twins.isEmpty()
                ? new ListingReview.Check(true, false, "No other listing shares this address or position.")
                : new ListingReview.Check(false, false,
                        "Same address or position as: " + String.join(", ", twins) + "."));

        boolean described = w.getDescription() != null && !w.getDescription().isBlank();
        out.add(new ListingReview.Check(described, false,
                described ? "Has a description." : "Has no description."));
        return out;
    }

    private static List<String> overlaps(List<WarehouseZone> zs) {
        List<String> found = new ArrayList<>();
        for (int i = 0; i < zs.size(); i++) {
            for (int j = i + 1; j < zs.size(); j++) {
                WarehouseZone a = zs.get(i);
                WarehouseZone b = zs.get(j);
                if (a.getFloorLevel() == b.getFloorLevel()
                        && spansCross(a.getLayoutX(), a.getLengthFt(), b.getLayoutX(), b.getLengthFt())
                        && spansCross(a.getLayoutY(), a.getWidthFt(), b.getLayoutY(), b.getWidthFt())) {
                    found.add(a.getCode() + " and " + b.getCode());
                }
            }
        }
        return found;
    }

    private static boolean spansCross(BigDecimal a, BigDecimal aLen, BigDecimal b, BigDecimal bLen) {
        return a.compareTo(b.add(bLen)) < 0 && b.compareTo(a.add(aLen)) < 0;
    }

    /** Goods the listing says it takes that no single zone could actually hold. */
    private static List<String> unservable(Warehouse w, List<WarehouseZone> active) {
        Set<String> building = w.getFacilities().stream().map(Facility::getCode)
                .collect(Collectors.toSet());
        return w.getSupportedGoods().stream()
                .filter(g -> (g.isHazardous() && !building.contains("HAZMAT_CERTIFIED"))
                        || active.stream().noneMatch(z ->
                                (z.getAllowedGoods().isEmpty() || z.getAllowedGoods().stream()
                                        .anyMatch(a -> a.getId().equals(g.getId())))
                                && (!g.isRequiresTemperatureControl() || z.isTemperatureControlled())
                                && (!g.isRequiresHumidityControl() || z.isHumidityControlled())))
                .map(GoodsCategory::getName).sorted().toList();
    }

    // ---- shaping -----------------------------------------------------------

    private List<ListingReview.Event> history(Long warehouseId) {
        return auditLogs.findTop50ByEntityTypeAndEntityIdOrderByCreatedAtDescIdDesc("Warehouse", warehouseId)
                .stream().map(this::event).toList();
    }

    private ListingReview.Event event(AuditLog a) {
        String note = null;
        if (a.getDetails() != null) {
            try {
                JsonNode n = json.readTree(a.getDetails());
                note = n.path("note").asText(null);
                if (n.path("locationConfirmed").asBoolean(false)) {
                    note = (note == null ? "" : note + " ") + "(Location confirmed.)";
                }
            } catch (JsonProcessingException e) {
                note = null;   // the entry itself still shows
            }
        }
        String what = Arrays.stream(ReviewDecision.values())
                .filter(d -> a.getAction().equals("WAREHOUSE_" + d.name()))
                .map(ReviewDecision::label).findFirst().orElseGet(() -> readable(a.getAction()));
        return new ListingReview.Event(a.getCreatedAt(),
                a.getActor() == null ? "System" : a.getActor().getFullName(), what, note);
    }

    private static ListingReview.Zone zone(WarehouseZone z) {
        return new ListingReview.Zone(z.getCode(), z.getName(), z.getLengthFt(), z.getWidthFt(),
                z.getHeightFt(), z.getUsableAreaSqft(), z.getFloorLevel(), z.getPricePerSqftMonth(),
                z.getStatus() == ZoneStatus.ACTIVE, z.isTemperatureControlled(), z.isHumidityControlled(),
                z.getAllowedGoods().stream().map(GoodsCategory::getName).sorted().toList());
    }

    private String company(User owner) {
        return profiles.findByUserId(owner.getId()).map(OwnerProfile::getCompanyName)
                .filter(c -> !c.isBlank()).orElseGet(owner::getFullName);
    }

    private static String plain(BigDecimal v) {
        return java.text.NumberFormat.getIntegerInstance(new Locale("en", "IN")).format(v);
    }

    private static String readable(String code) {
        String lower = code.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }
}
