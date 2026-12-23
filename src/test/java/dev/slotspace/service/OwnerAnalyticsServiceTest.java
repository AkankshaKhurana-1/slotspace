package dev.slotspace.service;

import dev.slotspace.domain.Warehouse;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.repository.report.OwnerReportDao;
import dev.slotspace.repository.report.OwnerReportDao.Activity;
import dev.slotspace.repository.report.OwnerReportDao.Days;
import dev.slotspace.repository.report.OwnerReportDao.Outcome;
import dev.slotspace.repository.report.OwnerReportDao.Zone;
import dev.slotspace.service.OwnerAnalyticsService.Report;
import dev.slotspace.service.OwnerAnalyticsService.Use;
import dev.slotspace.service.payment.PaymentMode;
import dev.slotspace.support.NotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("Owner analytics")
class OwnerAnalyticsServiceTest {

    private static final LocalDate MONTH = LocalDate.now(ZoneId.of("Asia/Kolkata")).withDayOfMonth(1);

    private final OwnerReportDao reports = mock(OwnerReportDao.class);
    private final WarehouseRepository warehouses = mock(WarehouseRepository.class);
    private final OwnerAnalyticsService service = new OwnerAnalyticsService(reports, warehouses, mock(PaymentMode.class));

    @BeforeEach
    void oneWarehouse() {
        Warehouse w = new Warehouse();
        w.setId(4L);
        w.setName("Mine");
        when(warehouses.findByOwnerIdOrderByCreatedAtDesc(7L)).thenReturn(List.of(w));
        when(reports.outcomes(any(), any(), any())).thenReturn(Map.of());
    }

    private static Zone zone(long id) {
        return new Zone(id, "Z" + id, "Zone", "Mine", BigDecimal.TEN, true);
    }

    @Test
    void somebodyElsesWarehouseIsNotFoundAndNothingIsRead() {
        assertThatThrownBy(() -> service.report(7L, 5L, 6)).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(reports);
    }

    @Test
    void theMonthsTheZonesAndTheTotalAreTheSameDays() {
        when(reports.zones(7L, null)).thenReturn(List.of(zone(1), zone(2), zone(3)));
        when(reports.monthsHeld(any(), any(), any(), any())).thenReturn(List.of(
                new Days(1L, MONTH.minusMonths(1), 30, 3, 0), new Days(1L, MONTH, 10, 0, 5),
                new Days(2L, MONTH, 10, 9, 0)));
        Report r = service.report(7L, null, 3);
        assertThat(r.overall().held()).isEqualTo(12);
        assertThat(r.use().stream().mapToLong(Use::held).sum()).isEqualTo(12);
        assertThat(r.zones().stream().mapToLong(z -> z.use().held()).sum()).isEqualTo(12);
        assertThat(r.zones()).extracting(z -> z.zone().id()).containsExactly(2L, 1L, 3L);   // no days at all goes last
        assertThat(r.use().get(0).booked()).isNull();   // not listed yet, which is not 0%
    }

    @Test
    void moneyIsKeptPerMonthAndPerZone() {
        when(reports.zones(7L, null)).thenReturn(List.of(zone(1)));
        when(reports.activity(any(), any(), any(), anyBoolean())).thenReturn(List.of(
                new Activity(1L, MONTH.minusMonths(1), 2, 1, new BigDecimal("100.50"), BigDecimal.ZERO),
                new Activity(1L, MONTH, 0, 0, BigDecimal.ZERO, new BigDecimal("40.25"))));
        Report r = service.report(7L, null, 3);
        assertThat(r.kept()).isEqualByComparingTo("60.25");
        assertThat(r.zones().get(0).kept()).isEqualByComparingTo("60.25");
        assertThat(r.months().get(1).requested()).isEqualTo(2);
    }

    @Test
    void requestsStillOpenDoNotCountAgainstTheOwner() {
        when(reports.outcomes(any(), any(), any())).thenReturn(Map.of(Outcome.BOOKED, 3, Outcome.DECLINED, 1,
                Outcome.WAITING_FOR_OWNER, 5, Outcome.WAITING_FOR_PAYMENT, 1));
        Report r = service.report(7L, 4L, 6);
        assertThat(r.settled()).isEqualTo(4);
        assertThat(r.conversion()).isEqualByComparingTo("75");
    }

    @ParameterizedTest
    @CsvSource({"3,1,1", "2000,667,1333", "7,7,0", "7,0,7", "600,199,1"})
    void bookedClosedAndFreeAlwaysMakeAHundred(long offered, long held, long closed) {
        Use u = new Use(MONTH, offered, held, closed);
        assertThat(u.booked().add(u.shut()).add(u.free())).isEqualByComparingTo("100");
        assertThat(u.shut().signum()).isNotNegative();
        assertThat(u.free().signum()).isNotNegative();
    }

    @ParameterizedTest
    @CsvSource({"0,Under an hour", "29,Under an hour", "30,1 hour", "300,5 hours", "2849,47 hours", "2880,2 days", "10080,7 days"})
    void answerTimesReadNaturally(long minutes, String said) {
        assertThat(OwnerAnalyticsService.inWords(Duration.ofMinutes(minutes))).isEqualTo(said);
    }
}
