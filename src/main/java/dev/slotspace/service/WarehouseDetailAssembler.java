package dev.slotspace.service;

import dev.slotspace.domain.*;
import dev.slotspace.domain.enums.BookingStatus;
import dev.slotspace.domain.enums.LocationPrecision;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.dto.response.WarehouseDetailView;
import dev.slotspace.dto.response.ZoneView;
import dev.slotspace.repository.*;
import dev.slotspace.service.allocation.AllocationRequest;
import dev.slotspace.service.allocation.RejectionReason;
import dev.slotspace.service.allocation.SpaceAllocationEngine;
import dev.slotspace.service.allocation.ZoneAllocation;
import dev.slotspace.support.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Builds the public detail page inside one read transaction, so no lazy
 * association is ever touched during rendering.
 *
 * <p>When the visitor supplies dates and an area, every zone is put through the
 * allocation engine and carries its verdict with the reasons. Without them the
 * zones are shown with their own availability only.
 */
@Service
public class WarehouseDetailAssembler {

    private static final DateTimeFormatter DAY =
            DateTimeFormatter.ofPattern("d MMMM yyyy").withZone(ZoneId.systemDefault());

    private final WarehouseRepository warehouses;
    private final WarehouseZoneRepository zones;
    private final WarehouseMediaRepository media;
    private final BookingRepository bookings;
    private final OwnerProfileRepository ownerProfiles;
    private final SpaceAllocationEngine engine;
    private final ZoneBlackoutRepository blackouts;

    public WarehouseDetailAssembler(WarehouseRepository warehouses, WarehouseZoneRepository zones,
                                    WarehouseMediaRepository media, BookingRepository bookings,
                                    OwnerProfileRepository ownerProfiles,
                                    SpaceAllocationEngine engine, ZoneBlackoutRepository blackouts) {
        this.warehouses = warehouses;
        this.zones = zones;
        this.media = media;
        this.bookings = bookings;
        this.ownerProfiles = ownerProfiles;
        this.engine = engine;
        this.blackouts = blackouts;
    }

    /**
     * @param request null when the visitor has not said what they need
     * @param viewerHasBooking true once the viewer holds a confirmed booking here,
     *                         which is the only point at which the exact address is shown
     * @param privilegedViewer the warehouse's own owner, or an administrator:
     *                         they may see it before it is published, and see
     *                         the exact address
     */
    @Transactional(readOnly = true)
    public WarehouseDetailView assemble(String slug, AllocationRequest request,
                                        boolean viewerHasBooking, boolean privilegedViewer) {

        Warehouse w = warehouses.findBySlug(slug)
                .orElseThrow(() -> new NotFoundException("Warehouse", slug));

        boolean visible = w.getStatus() == WarehouseStatus.VERIFIED;
        // Someone with a confirmed booking still needs the address after a listing comes off sale.
        if (!visible && !privilegedViewer && !viewerHasBooking) {
            throw new NotFoundException("Warehouse", slug);
        }

        List<WarehouseZone> all = zones.findByWarehouseIdOrderByCodeAsc(w.getId());

        // One pass of the engine for the whole warehouse when a request is given.
        Map<Long, ZoneAllocation> verdicts = new HashMap<>();
        if (request != null) {
            for (ZoneAllocation a : engine.evaluateZones(w, all, request)) {
                verdicts.put(a.zone().getId(), a);
            }
        }

        // Which zones are held, and by what kind of booking, over the window asked
        // for — or from today onwards when no window was given.
        LocalDate from = request != null ? request.startDate() : LocalDate.now();
        LocalDate to = request != null ? request.endDate() : LocalDate.now().plusDays(29);
        Set<Long> held = new HashSet<>();
        Set<Long> pending = new HashSet<>();
        List<Long> zoneIds = all.stream().map(WarehouseZone::getId).toList();
        if (!zoneIds.isEmpty()) {
            List<BookingStatus> occupying = new ArrayList<>(BookingStatus.HOLDING_STATUSES);
            occupying.add(BookingStatus.REQUESTED);
            for (Booking b : bookings.findConflictingForZones(zoneIds, from, to, occupying)) {
                Long zid = b.getZone().getId();
                if (BookingStatus.HOLDING_STATUSES.contains(b.getStatus())) {
                    held.add(zid);
                } else if (b.getStatus() == BookingStatus.REQUESTED) {
                    pending.add(zid);
                }
            }
        }

        // Zones the owner has closed for part of that time. With a request the engine has already said so.
        Set<Long> closed = request != null || zoneIds.isEmpty() ? Set.of()
                : blackouts.findOverlappingForZones(zoneIds, from, to).stream().map(b -> b.getZone().getId())
                        .collect(java.util.stream.Collectors.toSet());

        List<ZoneView> zoneViews = new ArrayList<>(all.size());
        for (WarehouseZone z : all) {
            zoneViews.add(toView(z, verdicts.get(z.getId()), held, pending, closed, request));
        }

        boolean showExact = viewerHasBooking || privilegedViewer;
        List<String> facilityNames = new ArrayList<>();
        List<String> securityNames = new ArrayList<>();
        for (Facility f : w.getFacilities()) {
            (f.isSecurityRelated() ? securityNames : facilityNames).add(f.getName());
        }
        facilityNames.sort(String::compareToIgnoreCase);
        securityNames.sort(String::compareToIgnoreCase);

        return new WarehouseDetailView(
                w.getId(), w.getSlug(), w.getName(), w.getDescription(),
                readable(w.getWarehouseType().name()),
                ownerCompany(w),
                w.getLocality(), w.getCity(), w.getState(), w.getPincode(),
                w.getLatitude(), w.getLongitude(),
                showExact,
                showExact ? addressLine(w) : null,
                w.getLocationPrecision() != LocationPrecision.VERIFIED,
                w.getTotalAreaSqft(), w.getUsableAreaSqft(),
                w.getStatus() == WarehouseStatus.VERIFIED,
                w.getVerifiedAt() == null ? null : DAY.format(w.getVerifiedAt()),
                w.getRatingAverage(), w.getRatingCount(),
                facilityNames, securityNames,
                w.getSupportedGoods().stream().map(GoodsCategory::getName).sorted().toList(),
                media.findPublicFor(w.getId()).stream()
                        .map(m -> new WarehouseDetailView.Photo(m.getPublicUrl(), m.getCaption())).toList(),
                zoneViews,
                planExtent(all, true), planExtent(all, false));
    }

    public boolean isOwnedBy(String slug, Long userId) {
        return warehouses.findOwnerId(idForSlug(slug)).map(userId::equals).orElse(false);
    }

    /** The id behind a slug, so a caller can check access before assembling. */
    @Transactional(readOnly = true)
    public Long idForSlug(String slug) {
        return warehouses.findBySlug(slug).map(Warehouse::getId).orElse(-1L);
    }

    // ------------------------------------------------------------------

    private ZoneView toView(WarehouseZone z, ZoneAllocation verdict,
                            Set<Long> held, Set<Long> pending, Set<Long> closed,
                            AllocationRequest request) {

        String state;
        List<String> reasons = List.of();
        BigDecimal price = BigDecimal.ZERO;
        BigDecimal utilisation = BigDecimal.ZERO;

        if (z.getStatus() != ZoneStatus.ACTIVE) {
            state = "INACTIVE";
        } else if (held.contains(z.getId())) {
            state = "HELD";
        } else if (verdict != null && !verdict.feasible()) {
            // A zone refused only because it is already taken reads as booked,
            // not as a poor fit: the distinction matters to the customer.
            boolean onlyBooked = verdict.rejections().size() == 1
                    && verdict.rejections().contains(RejectionReason.ALREADY_BOOKED);
            state = onlyBooked ? "HELD" : "UNAVAILABLE";
            reasons = verdict.rejections().stream().map(RejectionReason::message).toList();
        } else if (closed.contains(z.getId())) {
            state = "UNAVAILABLE";
            reasons = List.of(RejectionReason.OWNER_BLACKOUT.message());
        } else if (pending.contains(z.getId())) {
            state = "PENDING";
        } else {
            state = "AVAILABLE";
            if (verdict != null) {
                price = verdict.estimatedPrice();
                utilisation = verdict.utilisation().multiply(BigDecimal.valueOf(100))
                        .setScale(0, RoundingMode.HALF_UP);
            }
        }

        return new ZoneView(
                z.getId(), z.getCode(), z.getName(),
                z.getLengthFt(), z.getWidthFt(), z.getHeightFt(), z.getUsableAreaSqft(),
                z.getPalletCapacity(), z.getFloorLevel(), readable(z.getAccessPath().name()),
                z.getPricePerSqftMonth(), z.getMinBookingDays(),
                z.getAllowedGoods().stream().map(GoodsCategory::getName).sorted().toList(),
                z.getLayoutX(), z.getLayoutY(), z.getLayoutRotation(),
                state, reasons, price, utilisation);
    }

    /** Width or depth of the whole floor plan, in feet, with a small margin. */
    private BigDecimal planExtent(List<WarehouseZone> all, boolean width) {
        BigDecimal max = BigDecimal.ZERO;
        for (WarehouseZone z : all) {
            BigDecimal origin = width ? z.getLayoutX() : z.getLayoutY();
            BigDecimal size = width ? z.getLengthFt() : z.getWidthFt();
            if (origin == null || size == null) continue;
            max = max.max(origin.add(size));
        }
        return max.signum() == 0 ? BigDecimal.valueOf(100) : max.multiply(BigDecimal.valueOf(1.08));
    }

    private String ownerCompany(Warehouse w) {
        User owner = w.getOwner();
        if (owner == null) return null;
        return ownerProfiles.findByUserId(owner.getId())
                .map(OwnerProfile::getCompanyName)
                .filter(c -> c != null && !c.isBlank())
                .orElseGet(owner::getFullName);
    }

    private String addressLine(Warehouse w) {
        StringBuilder sb = new StringBuilder();
        if (w.getAddressLine1() != null) sb.append(w.getAddressLine1());
        if (w.getAddressLine2() != null) sb.append(", ").append(w.getAddressLine2());
        if (w.getLocality() != null) sb.append(", ").append(w.getLocality());
        sb.append(", ").append(w.getCity());
        if (w.getPincode() != null) sb.append(" ").append(w.getPincode());
        return sb.toString();
    }

    private String readable(String enumName) {
        String lower = enumName.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }
}
