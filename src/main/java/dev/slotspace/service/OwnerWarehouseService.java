package dev.slotspace.service;

import dev.slotspace.domain.*;
import dev.slotspace.domain.enums.*;
import dev.slotspace.dto.request.WarehouseForm;
import dev.slotspace.dto.request.ZoneForm;
import dev.slotspace.repository.*;
import dev.slotspace.service.review.ListingFacts;
import dev.slotspace.support.NotFoundException;
import dev.slotspace.support.Slugs;
import dev.slotspace.support.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * An owner's own warehouses and zones. Every method takes the acting owner's
 * id and checks it against the record: a URL alone is never authority.
 */
@Service
public class OwnerWarehouseService {

    private static final Logger log = LoggerFactory.getLogger(OwnerWarehouseService.class);

    private final WarehouseRepository warehouses;
    private final WarehouseZoneRepository zones;
    private final FacilityRepository facilities;
    private final GoodsCategoryRepository goods;
    private final UserRepository users;
    private final BookingRepository bookings;
    private final NotificationService notifications;
    private final AuditService audit;
    private final WarehouseMediaRepository media;
    private final WarehouseDocumentRepository documents;

    public OwnerWarehouseService(WarehouseRepository warehouses, WarehouseZoneRepository zones,
                                 FacilityRepository facilities, GoodsCategoryRepository goods,
                                 UserRepository users, BookingRepository bookings,
                                 NotificationService notifications, AuditService audit,
                                 WarehouseMediaRepository media, WarehouseDocumentRepository documents) {
        this.warehouses = warehouses;
        this.zones = zones;
        this.facilities = facilities;
        this.goods = goods;
        this.users = users;
        this.bookings = bookings;
        this.notifications = notifications;
        this.audit = audit;
        this.media = media;
        this.documents = documents;
    }

    // ---- read ---------------------------------------------------------

    @Transactional(readOnly = true)
    public Warehouse owned(Long warehouseId, Long ownerId) {
        Warehouse w = warehouses.findById(warehouseId)
                .orElseThrow(() -> new NotFoundException("Warehouse", warehouseId));
        if (!w.getOwner().getId().equals(ownerId)) {
            throw new NotFoundException("Warehouse", warehouseId);
        }
        return w;
    }

    @Transactional(readOnly = true)
    public WarehouseForm formFor(Long warehouseId, Long ownerId) {
        Warehouse w = owned(warehouseId, ownerId);
        WarehouseForm f = new WarehouseForm();
        f.setId(w.getId());
        f.setName(w.getName());
        f.setDescription(w.getDescription());
        f.setWarehouseType(w.getWarehouseType());
        f.setAddressLine1(w.getAddressLine1());
        f.setAddressLine2(w.getAddressLine2());
        f.setLocality(w.getLocality());
        f.setCity(w.getCity());
        f.setState(w.getState());
        f.setPincode(w.getPincode());
        f.setLatitude(w.getLatitude());
        f.setLongitude(w.getLongitude());
        f.setTotalAreaSqft(w.getTotalAreaSqft());
        f.setUsableAreaSqft(w.getUsableAreaSqft());
        f.setFacilityIds(w.getFacilities().stream().map(Facility::getId).toList());
        f.setGoodsCategoryIds(w.getSupportedGoods().stream().map(GoodsCategory::getId).toList());
        return f;
    }

    @Transactional(readOnly = true)
    public ZoneForm zoneFormFor(Long zoneId, Long ownerId) {
        WarehouseZone z = ownedZone(zoneId, ownerId);
        ZoneForm f = new ZoneForm();
        f.setId(z.getId());
        f.setCode(z.getCode());
        f.setName(z.getName());
        f.setLengthFt(z.getLengthFt());
        f.setWidthFt(z.getWidthFt());
        f.setHeightFt(z.getHeightFt());
        f.setUsableAreaSqft(z.getUsableAreaSqft());
        f.setPalletCapacity(z.getPalletCapacity());
        f.setFloorLevel(z.getFloorLevel());
        f.setAccessPath(z.getAccessPath());
        f.setPricePerSqftMonth(z.getPricePerSqftMonth());
        f.setMinBookingDays(z.getMinBookingDays());
        f.setStatus(z.getStatus());
        f.setTemperatureControlled(z.isTemperatureControlled());
        f.setHumidityControlled(z.isHumidityControlled());
        f.setLayoutX(z.getLayoutX());
        f.setLayoutY(z.getLayoutY());
        f.setLayoutRotation(z.getLayoutRotation());
        f.setAllowedGoodsIds(z.getAllowedGoods().stream().map(GoodsCategory::getId).toList());
        return f;
    }

    // ---- warehouse ------------------------------------------------------

    @Transactional
    public Warehouse create(WarehouseForm form, Long ownerId) {
        User owner = users.findById(ownerId)
                .orElseThrow(() -> new NotFoundException("User", ownerId));

        Warehouse w = new Warehouse();
        w.setOwner(owner);
        w.setSlug(Slugs.unique(form.getName() + "-" + form.getCity(),
                s -> warehouses.findBySlug(s).isPresent()));
        w.setStatus(WarehouseStatus.DRAFT);
        apply(form, w);
        Warehouse saved = warehouses.save(w);

        audit.record(ownerId, "WAREHOUSE_CREATED", "Warehouse", saved.getId());
        log.info("Owner {} created warehouse {}", ownerId, saved.getId());
        return saved;
    }

    @Transactional
    public Warehouse update(WarehouseForm form, Long ownerId) {
        Warehouse w = ownedForChange(form.getId(), ownerId);
        List<WarehouseZone> zs = zones.findByWarehouseIdOrderByCodeAsc(w.getId());
        String before = ListingFacts.of(w, zs);
        LocationPrecision precision = w.getLocationPrecision();
        apply(form, w);
        if (before.equals(ListingFacts.of(w, zs))) {
            w.setLocationPrecision(precision);   // nothing changed, so nothing is in doubt
        } else {
            backToReviewIfLive(w, "The owner edited the listing.");
        }
        Warehouse saved = warehouses.save(w);
        audit.record(ownerId, "WAREHOUSE_UPDATED", "Warehouse", saved.getId());
        return saved;
    }

    @Transactional
    public Warehouse submitForVerification(Long warehouseId, Long ownerId) {
        Warehouse w = ownedForChange(warehouseId, ownerId);
        switch (w.getStatus()) {
            case VERIFIED -> throw new ValidationException("This listing is already verified.");
            case PENDING_VERIFICATION -> throw new ValidationException(
                    "This listing is already waiting for review.");
            // Resubmitting must not be a way out of an administrator's decision.
            case SUSPENDED, REJECTED -> throw new ValidationException(
                    "An administrator closed this listing. Contact us to have it reopened.");
            default -> { }
        }
        List<WarehouseZone> zs = zones.findByWarehouseIdOrderByCodeAsc(warehouseId);
        if (zs.stream().noneMatch(z -> z.getStatus() == ZoneStatus.ACTIVE)) {
            throw new ValidationException(
                    "Add at least one zone that is on offer before submitting: a warehouse is booked by the zone.");
        }
        if (w.getLatitude() == null || w.getLongitude() == null) {
            throw new ValidationException(
                    "Set the map position so customers can see roughly where this is.");
        }
        if (documents.countByWarehouseId(warehouseId) == 0 || media.countByWarehouseId(warehouseId) == 0) {
            throw new ValidationException("Add at least one photo and one document showing your right "
                    + "to let this space. They are under Photos and documents.");
        }
        w.setStatus(WarehouseStatus.PENDING_VERIFICATION);
        w.setPausedByOwner(false);
        w.setVerificationNotes(null);
        Warehouse saved = warehouses.save(w);

        tellAdmins(saved, "was submitted for verification.");
        audit.record(ownerId, "WAREHOUSE_SUBMITTED", "Warehouse", saved.getId());
        return saved;
    }

    /**
     * The verified badge vouches for the facts on the page. When a live listing's
     * facts change it stops being shown until someone has looked at the new ones.
     */
    private void backToReviewIfLive(Warehouse w, String why) {
        if (w.isPausedByOwner()) {   // off sale already, but no longer what was verified
            w.setPausedByOwner(false);
            w.setVerificationNotes(why);
            return;
        }
        if (w.getStatus() != WarehouseStatus.VERIFIED) {
            return;
        }
        w.setStatus(WarehouseStatus.PENDING_VERIFICATION);
        w.setVerificationNotes(why);
        audit.recordWithin(w.getOwner().getId(), "WAREHOUSE_BACK_TO_REVIEW", "Warehouse", w.getId(),
                java.util.Map.of("note", why));
        tellAdmins(w, "was live and has been changed by its owner.");
    }

    private void tellAdmins(Warehouse w, String what) {
        notifications.notifyAdmins(NotificationType.WAREHOUSE_SUBMITTED,
                "A warehouse is waiting for review",
                w.getName() + " in " + w.getCity() + " " + what,
                "/admin/verification/" + w.getId());
    }

    /** As {@link #owned}, but locked against a decision being made at the same moment. */
    private Warehouse ownedForChange(Long warehouseId, Long ownerId) {
        return warehouses.lockById(warehouseId)
                .filter(w -> w.getOwner().getId().equals(ownerId))
                .orElseThrow(() -> new NotFoundException("Warehouse", warehouseId));
    }

    /** Takes a live listing off sale. Bookings already made stand. */
    @Transactional
    public void pause(Long warehouseId, Long ownerId) {
        Warehouse w = ownedForChange(warehouseId, ownerId);
        if (w.getStatus() != WarehouseStatus.VERIFIED) {
            throw new ValidationException("Only a live listing can be paused.");
        }
        w.setStatus(WarehouseStatus.INACTIVE);
        w.setPausedByOwner(true);
        audit.recordWithin(ownerId, "WAREHOUSE_PAUSED", "Warehouse", warehouseId, java.util.Map.of());
    }

    @Transactional
    public void resume(Long warehouseId, Long ownerId) {
        Warehouse w = ownedForChange(warehouseId, ownerId);
        if (!w.isPausedByOwner()) {
            throw new ValidationException("This listing cannot go straight back on sale. Submit it for verification.");
        }
        w.setPausedByOwner(false);
        w.setStatus(WarehouseStatus.VERIFIED);
        audit.recordWithin(ownerId, "WAREHOUSE_RESUMED", "Warehouse", warehouseId, java.util.Map.of());
    }

    /** Storage keys of files whose records are gone. */
    public record LeftOver(List<String> photos, List<String> documents) {}

    /**
     * Removes a listing that was never booked. What has been booked is part of
     * somebody's records, and what an administrator closed is part of ours.
     *
     * @return the stored files that belonged to it, for the caller to discard
     */
    @Transactional
    public LeftOver delete(Long warehouseId, Long ownerId) {
        Warehouse w = ownedForChange(warehouseId, ownerId);
        if (w.getStatus() == WarehouseStatus.SUSPENDED || w.getStatus() == WarehouseStatus.REJECTED) {
            throw new ValidationException("An administrator closed this listing, so it cannot be deleted. Contact us about it.");
        }
        if (bookings.existsByWarehouseId(warehouseId)) {
            throw new ValidationException("This warehouse has bookings, and those records are kept. Pause it to stop taking new ones.");
        }
        LeftOver files = new LeftOver(media.findAllFor(warehouseId).stream().map(m -> m.getStorageKey()).toList(),
                documents.findByWarehouseIdOrderByIdAsc(warehouseId).stream().map(d -> d.getStorageKey()).toList());
        audit.recordWithin(ownerId, "WAREHOUSE_DELETED", "Warehouse", warehouseId,
                java.util.Map.of("name", w.getName(), "city", w.getCity()));
        warehouses.delete(w);
        return files;
    }

    // ---- zones ------------------------------------------------------------

    @Transactional(readOnly = true)
    public WarehouseZone ownedZone(Long zoneId, Long ownerId) {
        WarehouseZone z = zones.findById(zoneId)
                .orElseThrow(() -> new NotFoundException("Zone", zoneId));
        if (!z.getWarehouse().getOwner().getId().equals(ownerId)) {
            throw new NotFoundException("Zone", zoneId);
        }
        return z;
    }

    @Transactional
    public WarehouseZone saveZone(Long warehouseId, ZoneForm form, Long ownerId) {
        Warehouse w = ownedForChange(warehouseId, ownerId);

        WarehouseZone z;
        if (form.getId() == null) {
            z = new WarehouseZone();
            z.setWarehouse(w);
        } else {
            z = ownedZone(form.getId(), ownerId);
            if (!z.getWarehouse().getId().equals(warehouseId)) {
                throw new ValidationException("That zone belongs to another warehouse.");
            }
        }

        String code = form.getCode().trim().toUpperCase(Locale.ROOT);
        boolean clash = zones.findByWarehouseIdOrderByCodeAsc(warehouseId).stream()
                .anyMatch(other -> other.getCode().equalsIgnoreCase(code)
                        && !other.getId().equals(form.getId()));
        if (clash) {
            throw new ValidationException("Another zone here already uses the code " + code + ".");
        }

        // Shrinking a zone that is already committed would make a held booking
        // impossible to honour, so it is refused rather than silently allowed.
        if (form.getId() != null && z.getUsableAreaSqft() != null
                && form.getUsableAreaSqft().compareTo(z.getUsableAreaSqft()) < 0) {
            BigDecimal largestHeld = bookings.largestHeldArea(
                    z.getId(), BookingStatus.HOLDING_STATUSES);
            if (largestHeld != null && form.getUsableAreaSqft().compareTo(largestHeld) < 0) {
                throw new ValidationException(
                        "A booking already holds " + largestHeld.stripTrailingZeros().toPlainString()
                        + " sq ft in this zone. Reduce it below that and the booking could not be honoured.");
            }
        }

        // The same goes for switching off the cooling under someone's goods.
        boolean losesClimate = (z.isTemperatureControlled() && !form.isTemperatureControlled())
                || (z.isHumidityControlled() && !form.isHumidityControlled());
        if (form.getId() != null && losesClimate
                && bookings.countHoldingForZone(z.getId(), BookingStatus.HOLDING_STATUSES) > 0) {
            throw new ValidationException("A booking already holds this zone, so its "
                    + "climate control cannot be removed until that booking ends.");
        }

        String before = form.getId() == null ? null : ListingFacts.of(z);

        z.setCode(code);
        z.setName(form.getName().trim());
        z.setLengthFt(form.getLengthFt());
        z.setWidthFt(form.getWidthFt());
        z.setHeightFt(form.getHeightFt());
        z.setUsableAreaSqft(form.getUsableAreaSqft());
        z.setPalletCapacity(form.getPalletCapacity());
        z.setFloorLevel(form.getFloorLevel());
        z.setAccessPath(form.getAccessPath());
        z.setPricePerSqftMonth(form.getPricePerSqftMonth());
        z.setMinBookingDays(form.getMinBookingDays());
        z.setStatus(form.getStatus());
        z.setTemperatureControlled(form.isTemperatureControlled());
        z.setHumidityControlled(form.isHumidityControlled());
        z.setLayoutX(form.getLayoutX() == null ? BigDecimal.ZERO : form.getLayoutX());
        z.setLayoutY(form.getLayoutY() == null ? BigDecimal.ZERO : form.getLayoutY());
        z.setLayoutRotation(form.getLayoutRotation() == null ? BigDecimal.ZERO : form.getLayoutRotation());

        Set<GoodsCategory> allowed = new LinkedHashSet<>(
                form.getAllowedGoodsIds().isEmpty()
                        ? List.of() : goods.findAllById(form.getAllowedGoodsIds()));
        z.getAllowedGoods().removeIf(GoodsCategory::isActive);
        z.getAllowedGoods().addAll(allowed);

        WarehouseZone saved = zones.save(z);
        // Price, minimum stay and availability stay the owner's to change freely.
        if (!ListingFacts.of(z).equals(before)) {
            backToReviewIfLive(w, "The owner " + (before == null ? "added" : "changed")
                    + " zone " + code + ".");
        }
        audit.record(ownerId, form.getId() == null ? "ZONE_CREATED" : "ZONE_UPDATED",
                "WarehouseZone", saved.getId());
        return saved;
    }

    /** Positions from the layout editor, saved in one go. */
    @Transactional
    public void saveLayout(Long warehouseId, Long ownerId,
                           java.util.Map<Long, BigDecimal[]> positions) {
        owned(warehouseId, ownerId);
        for (WarehouseZone z : zones.findByWarehouseIdOrderByCodeAsc(warehouseId)) {
            BigDecimal[] xy = positions.get(z.getId());
            if (xy == null) continue;
            z.setLayoutX(xy[0]);
            z.setLayoutY(xy[1]);
            zones.save(z);
        }
        audit.record(ownerId, "ZONE_LAYOUT_SAVED", "Warehouse", warehouseId);
    }

    @Transactional
    public void deleteZone(Long zoneId, Long ownerId) {
        WarehouseZone z = ownedZone(zoneId, ownerId);
        long held = bookings.countHoldingForZone(z.getId(), BookingStatus.HOLDING_STATUSES);
        if (held > 0) {
            throw new ValidationException(
                    "This zone is committed to " + held + (held == 1 ? " booking" : " bookings")
                    + ". Mark it inactive instead, so existing bookings stand.");
        }
        if (bookings.existsByZoneId(zoneId)) {
            throw new ValidationException("This zone has booking history, which is kept. Mark it inactive to stop offering it.");
        }
        zones.delete(z);
        audit.record(ownerId, "ZONE_DELETED", "WarehouseZone", zoneId);
    }

    // ---- shared ------------------------------------------------------------

    private void apply(WarehouseForm f, Warehouse w) {
        w.setName(f.getName().trim());
        w.setDescription(blank(f.getDescription()));
        w.setWarehouseType(f.getWarehouseType());
        w.setAddressLine1(f.getAddressLine1().trim());
        w.setAddressLine2(blank(f.getAddressLine2()));
        w.setLocality(blank(f.getLocality()));
        w.setCity(f.getCity().trim());
        w.setState(blank(f.getState()));
        w.setPincode(blank(f.getPincode()));
        w.setLatitude(f.getLatitude());
        w.setLongitude(f.getLongitude());
        // Coordinates an owner types are approximate until an administrator
        // confirms them during verification.
        w.setLocationPrecision(LocationPrecision.APPROXIMATE);
        w.setTotalAreaSqft(f.getTotalAreaSqft());
        w.setUsableAreaSqft(f.getUsableAreaSqft());

        // One that has been retired is no longer on the form, so its absence says nothing.
        w.getFacilities().removeIf(Facility::isActive);
        w.getFacilities().addAll(facilities.findAllById(f.getFacilityIds()));
        w.getSupportedGoods().removeIf(GoodsCategory::isActive);
        w.getSupportedGoods().addAll(goods.findAllById(f.getGoodsCategoryIds()));
    }

    private String blank(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
