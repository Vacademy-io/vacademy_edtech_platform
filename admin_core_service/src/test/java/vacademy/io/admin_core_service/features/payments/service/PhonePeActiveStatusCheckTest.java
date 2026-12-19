package vacademy.io.admin_core_service.features.payments.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vacademy.io.admin_core_service.features.payments.service.PaymentWebhookVerifier.Outcome;
import vacademy.io.admin_core_service.features.payments.service.PaymentWebhookVerifier.Result;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;
import vacademy.io.common.payment.enums.PaymentStatusEnum;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Asking PhonePe about a pending order: only a confirmed payment runs the webhook's PAID path. */
class PhonePeActiveStatusCheckTest {

    private PaymentWebhookVerifier verifier;
    private PaymentLogService paymentLogService;
    private PhonePeActiveStatusCheck check;
    private final AtomicLong now = new AtomicLong(1_000_000L);

    @BeforeEach
    void setUp() {
        verifier = mock(PaymentWebhookVerifier.class);
        paymentLogService = mock(PaymentLogService.class);
        check = new PhonePeActiveStatusCheck(verifier, paymentLogService);
        check.setClock(now::get);
    }

    @Test
    void completedAtPhonePeIsMarkedPaidOnce() {
        when(paymentLogService.findCurrentPaymentStatusForOrder("MP1", "PHONEPE")).thenReturn("PAYMENT_PENDING", "PAID");
        when(verifier.verifyPhonePe("MP1", PaymentStatusEnum.PAID))
                .thenReturn(new Outcome(Result.OK, "inst-1", "COMPLETED"));

        PhonePeActiveStatusCheck.Result result = check.check("MP1", "status");

        verify(paymentLogService, times(1)).updatePaymentLogsForWebhook("MP1", "PHONEPE", "PAID", "inst-1");
        assertEquals("PAID", result.paymentStatus());
        assertEquals(PhonePeActiveStatusCheck.Action.MARKED_PAID, result.action());
        assertEquals("COMPLETED", result.phonePeState());
    }

    @Test
    void alreadyPaidOrUnknownDoesNotAskPhonePe() {
        when(paymentLogService.findCurrentPaymentStatusForOrder("MP1", "PHONEPE")).thenReturn("PAID");
        when(paymentLogService.findCurrentPaymentStatusForOrder("nope", "PHONEPE")).thenReturn(null);

        assertEquals("PAID", check.check("MP1", "status").paymentStatus());
        assertNull(check.check("nope", "status").paymentStatus());
        verify(verifier, never()).verifyPhonePe(anyString(), any());
    }

    @Test
    void notConfirmedChangesNothing() {
        when(paymentLogService.findCurrentPaymentStatusForOrder("MP1", "PHONEPE")).thenReturn("PAYMENT_PENDING");
        when(verifier.verifyPhonePe("MP1", PaymentStatusEnum.PAID))
                .thenReturn(new Outcome(Result.AMOUNT_MISMATCH, "inst-1", "COMPLETED"));

        PhonePeActiveStatusCheck.Result result = check.check("MP1", "sweep");

        verify(paymentLogService, never()).updatePaymentLogsForWebhook(any(), any(), any(), any());
        assertEquals("PAYMENT_PENDING", result.paymentStatus());
        assertEquals(PhonePeActiveStatusCheck.Action.NONE, result.action());
    }

    @Test
    void askedAtMostOncePerIntervalPerOrder() {
        when(paymentLogService.findCurrentPaymentStatusForOrder("MP1", "PHONEPE")).thenReturn("PAYMENT_PENDING");
        when(verifier.verifyPhonePe("MP1", PaymentStatusEnum.PAID))
                .thenReturn(new Outcome(Result.STATUS_MISMATCH, "inst-1", "PENDING"));

        check.check("MP1", "status");
        check.check("MP1", "status");
        now.addAndGet(PhonePeActiveStatusCheck.MIN_INTERVAL_MS);
        check.check("MP1", "status");

        verify(verifier, times(2)).verifyPhonePe("MP1", PaymentStatusEnum.PAID);
    }

    @Test
    void applyFailureLeavesTheLogAndDoesNotThrow() {
        when(paymentLogService.findCurrentPaymentStatusForOrder("MP1", "PHONEPE")).thenReturn("PAYMENT_PENDING");
        when(verifier.verifyPhonePe("MP1", PaymentStatusEnum.PAID))
                .thenReturn(new Outcome(Result.OK, "inst-1", "COMPLETED"));
        doThrow(new RuntimeException("db")).when(paymentLogService)
                .updatePaymentLogsForWebhook("MP1", "PHONEPE", "PAID", "inst-1");

        PhonePeActiveStatusCheck.Result result = check.check("MP1", "status");

        assertEquals("PAYMENT_PENDING", result.paymentStatus());
        assertEquals(PhonePeActiveStatusCheck.Action.NONE, result.action());
    }
}
