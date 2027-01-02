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

/**
 * Asking Cashfree about an order whose webhook may have been missed: only a confirmed PAID answer
 * runs the webhook's PAID path, once; nothing else changes the log.
 */
class CashfreeActiveStatusCheckTest {

    private PaymentWebhookVerifier verifier;
    private PaymentLogService paymentLogService;
    private CashfreeActiveStatusCheck check;
    private final AtomicLong now = new AtomicLong(1_000_000L);

    @BeforeEach
    void setUp() {
        verifier = mock(PaymentWebhookVerifier.class);
        paymentLogService = mock(PaymentLogService.class);
        check = new CashfreeActiveStatusCheck(verifier, paymentLogService);
        check.setClock(now::get);
    }

    @Test
    void paidAtCashfreeRunsTheWebhookPaidPathOnce() {
        when(paymentLogService.findCurrentPaymentStatus("log-1")).thenReturn("PAYMENT_PENDING", "PAID");
        when(verifier.verifyCashfree("log-1", PaymentStatusEnum.PAID))
                .thenReturn(new Outcome(Result.OK, "inst-1", "PAID"));

        CashfreeActiveStatusCheck.Result result = check.check("log-1", "status");

        verify(paymentLogService, times(1)).updatePaymentLogsForWebhook("log-1", "CASHFREE", "PAID", "inst-1");
        assertEquals("PAID", result.paymentStatus());
        assertEquals(CashfreeActiveStatusCheck.Action.MARKED_PAID, result.action());
        assertEquals("PAID", result.cashfreeStatus());
    }

    @Test
    void alreadyPaidDoesNotAskCashfreeOrChangeAnything() {
        when(paymentLogService.findCurrentPaymentStatus("log-1")).thenReturn("PAID");

        CashfreeActiveStatusCheck.Result result = check.check("log-1", "status");

        verify(verifier, never()).verifyCashfree(anyString(), any());
        verify(paymentLogService, never()).updatePaymentLogsForWebhook(any(), any(), any(), any());
        assertEquals("PAID", result.paymentStatus());
        assertEquals(CashfreeActiveStatusCheck.Action.NONE, result.action());
    }

    @Test
    void unknownLogDoesNothing() {
        when(paymentLogService.findCurrentPaymentStatus("nope")).thenReturn(null);

        CashfreeActiveStatusCheck.Result result = check.check("nope", "status");

        verify(verifier, never()).verifyCashfree(anyString(), any());
        assertNull(result.paymentStatus());
    }

    @Test
    void cashfreeErrorLeavesTheLogUnchanged() {
        when(paymentLogService.findCurrentPaymentStatus("log-1")).thenReturn("PAYMENT_PENDING");
        when(verifier.verifyCashfree("log-1", PaymentStatusEnum.PAID))
                .thenReturn(new Outcome(Result.FETCH_ERROR, "inst-1", null));

        CashfreeActiveStatusCheck.Result result = check.check("log-1", "sweep");

        verify(paymentLogService, never()).updatePaymentLogsForWebhook(any(), any(), any(), any());
        assertEquals("PAYMENT_PENDING", result.paymentStatus());
        assertEquals(CashfreeActiveStatusCheck.Action.NONE, result.action());
    }

    @Test
    void notPaidAtCashfreeIsNeverMarkedFailed() {
        when(paymentLogService.findCurrentPaymentStatus("log-1")).thenReturn("PAYMENT_PENDING");
        when(verifier.verifyCashfree("log-1", PaymentStatusEnum.PAID))
                .thenReturn(new Outcome(Result.STATUS_MISMATCH, "inst-1", "EXPIRED"));

        CashfreeActiveStatusCheck.Result result = check.check("log-1", "sweep");

        verify(paymentLogService, never()).updatePaymentLogsForWebhook(any(), any(), any(), any());
        assertEquals("PAYMENT_PENDING", result.paymentStatus());
        assertEquals("EXPIRED", result.cashfreeStatus());
    }

    @Test
    void amountMismatchIsNotApplied() {
        when(paymentLogService.findCurrentPaymentStatus("log-1")).thenReturn("PAYMENT_PENDING");
        when(verifier.verifyCashfree("log-1", PaymentStatusEnum.PAID))
                .thenReturn(new Outcome(Result.AMOUNT_MISMATCH, "inst-1", "PAID"));

        check.check("log-1", "sweep");

        verify(paymentLogService, never()).updatePaymentLogsForWebhook(any(), any(), any(), any());
    }

    @Test
    void failedApplyIsReportedAsUnchangedAndDoesNotThrow() {
        when(paymentLogService.findCurrentPaymentStatus("log-1")).thenReturn("PAYMENT_PENDING");
        when(verifier.verifyCashfree("log-1", PaymentStatusEnum.PAID))
                .thenReturn(new Outcome(Result.OK, "inst-1", "PAID"));
        doThrow(new RuntimeException("invoice failed")).when(paymentLogService)
                .updatePaymentLogsForWebhook("log-1", "CASHFREE", "PAID", "inst-1");

        CashfreeActiveStatusCheck.Result result = check.check("log-1", "status");

        assertEquals("PAYMENT_PENDING", result.paymentStatus());
        assertEquals(CashfreeActiveStatusCheck.Action.NONE, result.action());
    }

    @Test
    void readErrorDoesNotThrow() {
        when(paymentLogService.findCurrentPaymentStatus("log-1")).thenThrow(new RuntimeException("db down"));

        CashfreeActiveStatusCheck.Result result = check.check("log-1", "status");

        assertNull(result.paymentStatus());
        verify(verifier, never()).verifyCashfree(anyString(), any());
    }

    @Test
    void cashfreeIsAskedAtMostOncePerIntervalPerOrder() {
        when(paymentLogService.findCurrentPaymentStatus("log-1")).thenReturn("PAYMENT_PENDING");
        when(verifier.verifyCashfree("log-1", PaymentStatusEnum.PAID))
                .thenReturn(new Outcome(Result.STATUS_MISMATCH, "inst-1", "ACTIVE"));

        check.check("log-1", "status");
        now.addAndGet(CashfreeActiveStatusCheck.MIN_INTERVAL_MS - 1);
        check.check("log-1", "status");
        verify(verifier, times(1)).verifyCashfree("log-1", PaymentStatusEnum.PAID);

        now.addAndGet(1);
        check.check("log-1", "status");
        verify(verifier, times(2)).verifyCashfree("log-1", PaymentStatusEnum.PAID);
    }
}
