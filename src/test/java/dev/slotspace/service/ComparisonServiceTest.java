package dev.slotspace.service;

import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.WarehouseZone;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.domain.enums.ZoneStatus;
import dev.slotspace.repository.SavedWarehouseRepository;
import dev.slotspace.repository.WarehouseMediaRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.service.ComparisonService.Comparison;
import dev.slotspace.service.ComparisonService.Need;
import dev.slotspace.service.ComparisonService.Row;
import dev.slotspace.service.allocation.RejectionReason;
import dev.slotspace.service.allocation.SpaceAllocationEngine;
import dev.slotspace.service.allocation.ZoneAllocation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("Comparison")
class ComparisonServiceTest {

    private final WarehouseRepository warehouses = mock(WarehouseRepository.class);
    private final SpaceAllocationEngine engine = mock(SpaceAllocationEngine.class);
    private final ComparisonService service = new ComparisonService(warehouses, mock(WarehouseMediaRepository.class),
            mock(SavedWarehouseRepository.class), engine);
    private final Need need = new Need(new BigDecimal("500"), LocalDate.now(), LocalDate.now().plusDays(29), null);

    @Test
    void repeatsUnlistedAndExtrasAreLeftOut() {
        listed("a", WarehouseStatus.VERIFIED, "10", "5000");
        listed("b", WarehouseStatus.SUSPENDED, "10", "5000");
        Comparison c = service.compare(Arrays.asList("a", "a", null, " ", "b", "gone"), null, null);
        assertThat(c.columns()).extracting("slug").containsExactly("a");
        assertThat(c.missing()).isEqualTo(2);
        for (String s : List.of("c", "d", "e", "f")) {
            listed(s, WarehouseStatus.VERIFIED, "10", "5000");
        }
        assertThat(service.compare(List.of("a", "c", "d", "e", "f"), null, null).columns()).hasSize(4);
    }

    @Test
    void theCheapestStayIsMarkedOnceAndOneThatCannotTakeItIsNot() {
        listed("dear", WarehouseStatus.VERIFIED, "12", "6000");
        listed("cheap", WarehouseStatus.VERIFIED, "10", "5000");
        listed("full", WarehouseStatus.VERIFIED, "1", null);
        Row stay = service.compare(List.of("dear", "cheap", "full"), need, null).groups().get(0).rows().get(0);
        assertThat(stay.cells()).extracting("text").containsExactly("₹6,000", "₹5,000", "Cannot take it");
        assertThat(stay.cells()).extracting("best").containsExactly(null, "Lowest", null);
        assertThat(stay.differs()).isTrue();
    }

    @Test
    void aTieHasNoWinner() {
        assertThat(ComparisonService.lowest(List.of(new BigDecimal("5.00"), new BigDecimal("5")))).isEqualTo(-1);
        assertThat(ComparisonService.lowest(Arrays.asList(null, new BigDecimal("5")))).isEqualTo(-1);
        assertThat(ComparisonService.lowest(Arrays.asList(null, new BigDecimal("6"), new BigDecimal("5")))).isEqualTo(2);
    }

    private void listed(String slug, WarehouseStatus status, String rate, String total) {
        Warehouse w = new Warehouse();
        w.setId((long) slug.hashCode());
        w.setSlug(slug);
        w.setName(slug);
        w.setCity("Pune");
        w.setStatus(status);
        WarehouseZone z = new WarehouseZone();
        z.setCode("Z1");
        z.setStatus(ZoneStatus.ACTIVE);
        z.setUsableAreaSqft(new BigDecimal("1000"));
        z.setPricePerSqftMonth(new BigDecimal(rate));
        when(warehouses.findBySlug(slug)).thenReturn(Optional.of(w));
        when(engine.evaluateWarehouse(eq(w), any())).thenReturn(List.of(total == null
                ? ZoneAllocation.rejected(z, List.of(RejectionReason.ALREADY_BOOKED))
                : ZoneAllocation.allow(z, new BigDecimal("500"), new BigDecimal(total))));
        when(engine.price(any(), any(), anyLong())).thenReturn(BigDecimal.TEN);
    }
}
