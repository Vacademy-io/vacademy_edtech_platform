package vacademy.io.admin_core_service.features.payments.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.payments.enums.WebHookStatus;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A gateway account shared with another site or app sends us events for payments our checkout
 * never made. They are marked IGNORED, not FAILED, and change nothing; our own events go on.
 */
class ForeignWebhookIgnoredTest {

    private WebHookService webHooks;
    private PaymentLogService paymentLogService;

    @BeforeEach
    void setUp() {
        webHooks = mock(WebHookService.class);
        paymentLogService = mock(PaymentLogService.class);
        when(webHooks.saveWebhook(anyString(), anyString(), isNull())).thenReturn("wh-1");
    }

    // ---- Stripe ----

    private StripeWebHookService stripe() {
        StripeWebHookService service = new StripeWebHookService();
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "webHookService", webHooks);
        ReflectionTestUtils.setField(service, "paymentLogService", paymentLogService);
        return service;
    }

    @Test
    void aStripePaymentLinkCheckoutIsIgnored() {
        String payload = "{\"type\":\"checkout.session.completed\",\"data\":{\"object\":"
                + "{\"id\":\"cs_1\",\"metadata\":{},\"payment_link\":\"plink_1\"}}}";

        ResponseEntity<String> answer = stripe().processWebHook(payload, "sig");

        assertEquals(200, answer.getStatusCode().value());
        verify(webHooks).updateWebHookStatus("wh-1", WebHookStatus.IGNORED,
                "Ignored: no instituteId or orderId in metadata, not a Vacademy checkout (checkout.session.completed)");
        verifyNoInteractions(paymentLogService);
    }

    @Test
    void aStripeEventWithOurOrderButNoInstituteStillFails() {
        String payload = "{\"type\":\"payment_intent.succeeded\",\"data\":{\"object\":"
                + "{\"id\":\"pi_1\",\"metadata\":{\"orderId\":\"log-1\"}}}}";

        stripe().processWebHook(payload, "sig");

        verify(webHooks).updateWebHookStatus("wh-1", WebHookStatus.FAILED, "Missing instituteId in metadata");
    }

    // ---- Cashfree ----

    private PaymentLogRepository logs;
    private PaymentWebhookVerifier verifier;

    private CashfreeWebHookService cashfree() {
        logs = mock(PaymentLogRepository.class);
        verifier = mock(PaymentWebhookVerifier.class);
        CashfreeWebHookService service = new CashfreeWebHookService();
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "webHookService", webHooks);
        ReflectionTestUtils.setField(service, "paymentLogService", paymentLogService);
        ReflectionTestUtils.setField(service, "paymentLogRepository", logs);
        ReflectionTestUtils.setField(service, "webhookVerifier", verifier);
        return service;
    }

    private static String cashfreeEvent(String orderId, String tags) {
        return "{\"type\":\"PAYMENT_SUCCESS_WEBHOOK\",\"data\":{\"order\":{\"order_id\":\"" + orderId + "\","
                + "\"order_tags\":" + tags + "},\"payment\":{\"payment_status\":\"SUCCESS\"}}}";
    }

    @Test
    void aCashfreeOrderOfAnotherAppIsIgnored() {
        CashfreeWebHookService service = cashfree();
        when(logs.existsById("GCC0001")).thenReturn(false);

        ResponseEntity<String> answer = service.processWebHook(
                cashfreeEvent("GCC0001", "{\"plan\":\"pro\",\"period\":\"q\"}"), "sig", "1", "inst-1");

        assertEquals(200, answer.getStatusCode().value());
        verify(webHooks).updateWebHookStatus(eq("wh-1"), eq(WebHookStatus.IGNORED),
                startsWith("Ignored: order GCC0001 is not a Vacademy checkout order"));
        verifyNoInteractions(paymentLogService);
    }

    @Test
    void aCashfreeEventWithNoOrderIsIgnoredWithA200() {
        ResponseEntity<String> answer = cashfree().processWebHook(
                "{\"type\":\"WEBHOOK\",\"data\":{\"test_object\":{}}}", "sig", "1", "inst-1");

        assertEquals(200, answer.getStatusCode().value());
        verify(webHooks).updateWebHookStatus("wh-1", WebHookStatus.IGNORED,
                "Ignored: no order_id, not a payment event (WEBHOOK)");
    }

    @Test
    void aCashfreeRefundEventWithNoTopLevelOrderStaysFailedAsBefore() {
        ResponseEntity<String> answer = cashfree().processWebHook(
                "{\"type\":\"REFUND_STATUS_WEBHOOK\",\"data\":{\"refund\":{\"order_id\":\"log-9\"}}}",
                "sig", "1", "inst-1");

        assertEquals(400, answer.getStatusCode().value());
        verify(webHooks).updateWebHookStatus("wh-1", WebHookStatus.FAILED, "Missing order_id");
    }

    @Test
    void ourCashfreeOrderIsStillApplied() {
        CashfreeWebHookService service = cashfree();

        service.processWebHook(cashfreeEvent("log-1", "{\"instituteId\":\"inst-1\"}"), "sig", "1", "inst-1");

        verify(paymentLogService).updatePaymentLogsByOrderId("log-1", "PAID", "inst-1");
        verify(webHooks).updateWebHookStatus("wh-1", WebHookStatus.PROCESSED, null);
    }

    @Test
    void anUntaggedOrderThatIsOurPaymentLogIsStillApplied() {
        CashfreeWebHookService service = cashfree();
        when(logs.existsById("log-2")).thenReturn(true);

        service.processWebHook(cashfreeEvent("log-2", "null"), "sig", "1", "inst-1");

        verify(paymentLogService).updatePaymentLogsByOrderId(eq("log-2"), eq("PAID"), any());
    }
}
