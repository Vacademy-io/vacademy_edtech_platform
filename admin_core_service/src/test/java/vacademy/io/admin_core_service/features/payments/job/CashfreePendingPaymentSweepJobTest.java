package vacademy.io.admin_core_service.features.payments.job;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.payments.service.CashfreeActiveStatusCheck;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CashfreePendingPaymentSweepJobTest {

    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");

    private PaymentLogRepository repository;
    private CashfreeActiveStatusCheck check;

    @BeforeEach
    void setUp() {
        repository = mock(PaymentLogRepository.class);
        check = mock(CashfreeActiveStatusCheck.class);
    }

    private CashfreePendingPaymentSweepJob job(boolean enabled) {
        return new CashfreePendingPaymentSweepJob(repository, check, enabled, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void selectsPendingCashfreeLogsBetweenFifteenMinutesAndThreeDaysOld() {
        when(repository.findIdsByVendorAndStatusCreatedBetween(anyString(), anyString(), any(), any(), anyInt()))
                .thenReturn(List.of());

        job(true).sweep();

        LocalDateTime now = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
        verify(repository).findIdsByVendorAndStatusCreatedBetween("CASHFREE", "PAYMENT_PENDING",
                now.minusDays(3), now.minusMinutes(15), 200);
    }

    @Test
    void checksEachOrderAndCountsThePaidOnes() {
        when(repository.findIdsByVendorAndStatusCreatedBetween(anyString(), anyString(), any(), any(), anyInt()))
                .thenReturn(List.of("a", "b", "c"));
        when(check.check("a", "sweep")).thenReturn(new CashfreeActiveStatusCheck.Result("PAID",
                CashfreeActiveStatusCheck.Action.MARKED_PAID, "PAID"));
        when(check.check("b", "sweep")).thenThrow(new RuntimeException("boom"));
        when(check.check("c", "sweep")).thenReturn(new CashfreeActiveStatusCheck.Result("PAYMENT_PENDING",
                CashfreeActiveStatusCheck.Action.NONE, "ACTIVE"));

        int[] counts = job(true).sweep();

        assertArrayEquals(new int[] { 3, 1, 1 }, counts);
        verify(check).check("c", "sweep");
    }

    @Test
    void disabledJobDoesNothing() {
        job(false).run();

        verifyNoInteractions(repository);
        verify(check, never()).check(anyString(), anyString());
    }

    @Test
    void runNeverThrows() {
        when(repository.findIdsByVendorAndStatusCreatedBetween(anyString(), anyString(), any(), any(), anyInt()))
                .thenThrow(new RuntimeException("db down"));

        job(true).run();
    }
}
