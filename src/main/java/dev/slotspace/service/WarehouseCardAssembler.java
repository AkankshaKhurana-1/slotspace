package dev.slotspace.service;

import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseMedia;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.dto.response.WarehouseCardView;
import dev.slotspace.repository.SavedWarehouseRepository;
import dev.slotspace.repository.WarehouseMediaRepository;
import dev.slotspace.repository.WarehouseZoneRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** Turns warehouse entities into flat card views for templates and the JSON API. */
@Service
public class WarehouseCardAssembler {

    private final WarehouseZoneRepository zones;
    private final WarehouseMediaRepository media;
    private final SavedWarehouseRepository saved;

    public WarehouseCardAssembler(WarehouseZoneRepository zones,
                                  WarehouseMediaRepository media,
                                  SavedWarehouseRepository saved) {
        this.zones = zones;
        this.media = media;
        this.saved = saved;
    }

    @Transactional(readOnly = true)
    public List<WarehouseCardView> cards(List<Warehouse> warehouses, Long viewerId) {
        Set<Long> savedIds = viewerId == null
                ? Set.of()
                : Set.copyOf(saved.findWarehouseIds(viewerId));
        return warehouses.stream().map(w -> card(w, savedIds.contains(w.getId()))).toList();
    }

    @Transactional(readOnly = true)
    public WarehouseCardView card(Warehouse w, boolean isSaved) {
        List<WarehouseZone> active = zones.findByWarehouseIdAndStatus(w.getId(), ZoneStatus.ACTIVE);

        BigDecimal smallest = active.stream()
                .map(WarehouseZone::getUsableAreaSqft)
                .min(Comparator.naturalOrder()).orElse(BigDecimal.ZERO);
        BigDecimal largest = active.stream()
                .map(WarehouseZone::getUsableAreaSqft)
                .max(Comparator.naturalOrder()).orElse(BigDecimal.ZERO);
        BigDecimal fromPrice = active.stream()
                .map(WarehouseZone::getPricePerSqftMonth)
                .min(Comparator.naturalOrder()).orElse(BigDecimal.ZERO);

        String image = media.findByWarehouseIdOrderBySortOrderAsc(w.getId()).stream()
                .map(WarehouseMedia::getPublicUrl)
                .findFirst().orElse(null);

        return new WarehouseCardView(
                w.getId(), w.getSlug(), w.getName(), w.getCity(), w.getLocality(),
                w.getWarehouseType().name(), w.getUsableAreaSqft(), active.size(),
                smallest, largest, fromPrice, w.getRatingAverage(), w.getRatingCount(),
                w.isVerified(), image, isSaved, null, null);
    }
}
