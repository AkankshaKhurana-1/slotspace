package dev.slotspace.review;

import dev.slotspace.domain.User;
import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.dto.request.ZoneForm;
import dev.slotspace.repository.BookingRepository;
import dev.slotspace.repository.FacilityRepository;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.repository.UserRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.repository.WarehouseZoneRepository;
import dev.slotspace.service.AuditService;
import dev.slotspace.service.NotificationService;
import dev.slotspace.service.OwnerWarehouseService;
import dev.slotspace.support.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The verified badge describes what is on the page now, zones included. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class OwnerEditsLiveListingTest {

    @Mock WarehouseRepository warehouses;
    @Mock WarehouseZoneRepository zones;
    @Mock FacilityRepository facilities;
    @Mock GoodsCategoryRepository goods;
    @Mock UserRepository users;
    @Mock BookingRepository bookings;
    @Mock NotificationService notifications;
    @Mock AuditService audit;
    @Mock dev.slotspace.repository.WarehouseMediaRepository media;
    @Mock dev.slotspace.repository.WarehouseDocumentRepository documents;

    private OwnerWarehouseService service;
    private Warehouse w;

    @BeforeEach
    void setUp() {
        service = new OwnerWarehouseService(warehouses, zones, facilities, goods, users, bookings,
                notifications, audit, media, documents);
        User owner = new User();
        owner.setId(2L);
        w = new Warehouse();
        w.setId(1L);
        w.setOwner(owner);
        w.setName("Shed");
        w.setCity("Pune");
        w.setLatitude(BigDecimal.ONE);
        w.setLongitude(BigDecimal.ONE);
        w.setStatus(WarehouseStatus.VERIFIED);
        WarehouseZone z = new WarehouseZone();
        z.setId(5L);
        z.setWarehouse(w);
        z.setCode("A1");
        z.setName("Bay");
        z.setLengthFt(new BigDecimal("40"));
        z.setWidthFt(new BigDecimal("30"));
        z.setHeightFt(new BigDecimal("20"));
        z.setUsableAreaSqft(new BigDecimal("1000"));
        z.setPricePerSqftMonth(new BigDecimal("12"));
        z.setStatus(ZoneStatus.ACTIVE);
        when(warehouses.lockById(1L)).thenReturn(Optional.of(w));
        when(warehouses.save(any())).thenAnswer(c -> c.getArgument(0));
        when(zones.findById(5L)).thenReturn(Optional.of(z));
        when(zones.findByWarehouseIdOrderByCodeAsc(1L)).thenReturn(List.of(z));
        when(zones.save(any())).thenAnswer(c -> c.getArgument(0));
    }

    @Test
    @DisplayName("repricing a zone leaves the listing live")
    void priceIsTheOwners() {
        ZoneForm f = service.zoneFormFor(5L, 2L);
        f.setPricePerSqftMonth(new BigDecimal("15"));
        f.setMinBookingDays(10);
        service.saveZone(1L, f, 2L);

        assertThat(w.getStatus()).isEqualTo(WarehouseStatus.VERIFIED);
        verify(notifications, never()).notifyAdmins(any(), any(), any(), any());
    }

    @Test
    @DisplayName("claiming cooling on a live listing sends it back for review")
    void newClaimsAreReviewed() {
        ZoneForm f = service.zoneFormFor(5L, 2L);
        f.setTemperatureControlled(true);
        service.saveZone(1L, f, 2L);

        assertThat(w.getStatus()).isEqualTo(WarehouseStatus.PENDING_VERIFICATION);
        verify(notifications).notifyAdmins(any(), any(), any(), any());
        verify(audit).recordWithin(any(), org.mockito.ArgumentMatchers.eq("WAREHOUSE_BACK_TO_REVIEW"),
                any(), any(), any());
    }

    @ParameterizedTest
    @EnumSource(value = WarehouseStatus.class,
            names = {"SUSPENDED", "REJECTED", "PENDING_VERIFICATION", "VERIFIED"})
    @DisplayName("resubmitting cannot undo an administrator's decision")
    void cannotResubmit(WarehouseStatus status) {
        w.setStatus(status);
        assertThatThrownBy(() -> service.submitForVerification(1L, 2L))
                .isInstanceOf(ValidationException.class);
        assertThat(w.getStatus()).isEqualTo(status);
    }

    @Test
    @DisplayName("a listing sent back for changes can be resubmitted")
    void canAnswerARequestForChanges() {
        w.setStatus(WarehouseStatus.CHANGES_REQUESTED);
        when(media.countByWarehouseId(1L)).thenReturn(1L);
        assertThatThrownBy(() -> service.submitForVerification(1L, 2L))
                .hasMessageContaining("one photo and one document");
        when(documents.countByWarehouseId(1L)).thenReturn(1L);
        service.submitForVerification(1L, 2L);
        assertThat(w.getStatus()).isEqualTo(WarehouseStatus.PENDING_VERIFICATION);
    }
}
