package vacademy.io.admin_core_service.features.payments.job;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.payments.service.PhonePeActiveStatusCheck;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PhonePePendingPaymentSweepJobTest {

    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");

    private PaymentLogRepository repository;
    private PaymentLogService paymentLogService;
    private PhonePeActiveStatusCheck check;

    @BeforeEach
    void setUp() {
        repository = mock(PaymentLogRepository.class);
        paymentLogService = mock(PaymentLogService.class);
        check = mock(PhonePeActiveStatusCheck.class);
    }

    private PhonePePendingPaymentSweepJob job(boolean enabled) {
        return new PhonePePendingPaymentSweepJob(repository, paymentLogService, check, enabled,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void asksOncePerGatewayOrderAndCountsPaid() {
        LocalDateTime now = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
        when(repository.findIdsByVendorAndStatusCreatedBetween("PHONEPE", "PAYMENT_PENDING",
                now.minusDays(3), now.minusMinutes(15), 200)).thenReturn(List.of("log-1", "log-2", "log-3"));
        when(paymentLogService.findGatewayOrderId("log-1")).thenReturn("MP1");
        when(paymentLogService.findGatewayOrderId("log-2")).thenReturn("MP1");
        when(paymentLogService.findGatewayOrderId("log-3")).thenReturn("log-3");
        when(check.check("MP1", "sweep")).thenReturn(
                new PhonePeActiveStatusCheck.Result("PAID", PhonePeActiveStatusCheck.Action.MARKED_PAID, "COMPLETED"));
        when(check.check("log-3", "sweep")).thenThrow(new RuntimeException("boom"));

        int[] counts = job(true).sweep();

        assertArrayEquals(new int[] { 2, 1, 1 }, counts);
        verify(check, times(1)).check("MP1", "sweep");
    }

    @Test
    void disabledDoesNothing() {
        job(false).run();
        verifyNoInteractions(repository, check, paymentLogService);
    }
}
