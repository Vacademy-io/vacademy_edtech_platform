package vacademy.io.admin_core_service.features.payments.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.institute.service.InstitutePaymentGatewayMappingService;
import vacademy.io.admin_core_service.features.payments.enums.WebHookStatus;
import vacademy.io.admin_core_service.features.payments.manager.EasebuzzPaymentManager;
import vacademy.io.admin_core_service.features.payments.manager.EasebuzzPaymentManager.EasebuzzTransaction;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService.WebhookOrderMatch;
import vacademy.io.common.exceptions.VacademyException;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Easebuzz webhook and browser return: a payment log changes only after Easebuzz itself
 * confirms the claim with the owning institute's keys; the return route only forwards.
 */
class EasebuzzWebHookServiceTest {

    private static final Map<String, Object> CONFIG = Map.of("merchantKey", "KEY1", "saltKey", "SALT1");
    private static final String UDF2 = "aHR0cHM6Ly9sZWFybi5leGFtcGxlLmNvbS9wYXltZW50LXJlc3VsdD9vcmRlcklkPU9SREVSLTEm"
            + "aW5zdGl0dXRlSWQ9aW5zdC0xJnZlbmRvcj1FQVNFQlVaWg";
    private static final String RESPONSE_HASH = "b2fc0fa8aab699f34506126d4aa984302f77fc0d15013a43ef17b8b79cecba46"
            + "6185e68bc946e8076fba3fa94f0104ef5a673d1fd3f638eb6a25290c098c3865";

    private PaymentLogService paymentLogService;
    private InstitutePaymentGatewayMappingService mappingService;
    private EasebuzzPaymentManager manager;
    private WebHookService webHookService;
    private EasebuzzWebHookService service;

    @BeforeEach
    void setUp() {
        paymentLogService = mock(PaymentLogService.class);
        mappingService = mock(InstitutePaymentGatewayMappingService.class);
        manager = mock(EasebuzzPaymentManager.class);
        webHookService = mock(WebHookService.class);
        when(webHookService.saveWebhook(anyString(), anyString(), any())).thenReturn("wh-1");
        when(mappingService.findInstitutePaymentGatewaySpecifData("EASEBUZZ", "inst-1")).thenReturn(CONFIG);
        when(manager.defaultReturnPage(any())).thenReturn("https://learner.vacademy.io/payment-result");

        service = new EasebuzzWebHookService();
        ReflectionTestUtils.setField(service, "webHookService", webHookService);
        ReflectionTestUtils.setField(service, "paymentLogService", paymentLogService);
        ReflectionTestUtils.setField(service, "verifier",
                new EasebuzzPaymentVerifier(paymentLogService, mappingService, manager));
        ReflectionTestUtils.setField(service, "webhookVerifier", mock(PaymentWebhookVerifier.class));
        ReflectionTestUtils.setField(service, "gatewayMappingService", mappingService);
        ReflectionTestUtils.setField(service, "easebuzzPaymentManager", manager);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
    }

    private void logExists(double amount) {
        when(paymentLogService.matchWebhookOrder("ORDER-1", "EASEBUZZ")).thenReturn(
                new WebhookOrderMatch(List.of("ORDER-1"), List.of(amount), Set.of("inst-1"), Set.of(), List.of()));
    }

    private void noLog() {
        when(paymentLogService.matchWebhookOrder("ORDER-1", "EASEBUZZ")).thenReturn(
                new WebhookOrderMatch(List.of(), List.of(), Set.of(), Set.of(), List.of()));
    }

    private void easebuzzSays(String status, String amount) {
        when(manager.fetchTransaction("ORDER-1", CONFIG))
                .thenReturn(new EasebuzzTransaction("ORDER-1", status, new BigDecimal(amount), "E1", "UPI"));
    }

    private static Map<String, String> form(String status) {
        Map<String, String> form = new HashMap<>();
        form.put("txnid", "ORDER-1");
        form.put("status", status);
        form.put("udf1", "inst-1");
        form.put("amount", "499.5");
        return form;
    }

    @Test
    @DisplayName("success confirmed by Easebuzz with the right amount marks the order paid")
    void confirmedSuccessIsApplied() {
        logExists(499.5);
        easebuzzSays("success", "499.50");

        ResponseEntity<String> response = service.processWebHook(form("success"));

        assertEquals(200, response.getStatusCode().value());
        verify(paymentLogService).updatePaymentLogsForWebhook("ORDER-1", "EASEBUZZ", "PAID", "inst-1");
        verify(webHookService).updateWebHookStatus("wh-1", WebHookStatus.PROCESSED, null);
    }

    @Test
    @DisplayName("a success claim Easebuzz does not confirm changes nothing")
    void forgedSuccessIsNotApplied() {
        logExists(499.5);
        easebuzzSays("pending", "499.5");

        ResponseEntity<String> response = service.processWebHook(form("success"));

        assertEquals(200, response.getStatusCode().value());
        verify(paymentLogService, never()).updatePaymentLogsForWebhook(any(), any(), any(), any());
    }

    @Test
    @DisplayName("a success for a different amount changes nothing")
    void wrongAmountIsNotApplied() {
        logExists(499.5);
        easebuzzSays("success", "1.00");

        service.processWebHook(form("success"));

        verify(paymentLogService, never()).updatePaymentLogsForWebhook(any(), any(), any(), any());
    }

    @Test
    @DisplayName("when Easebuzz cannot be asked the webhook is answered 503 so it is sent again")
    void gatewayDownAsksForRetry() {
        logExists(499.5);
        when(manager.fetchTransaction("ORDER-1", CONFIG)).thenThrow(new VacademyException("down"));

        assertEquals(503, service.processWebHook(form("success")).getStatusCode().value());
        verify(paymentLogService, never()).updatePaymentLogsForWebhook(any(), any(), any(), any());
    }

    @Test
    @DisplayName("a cancelled payment confirmed by Easebuzz marks the order failed")
    void confirmedFailureIsApplied() {
        logExists(499.5);
        easebuzzSays("userCancelled", "499.5");

        service.processWebHook(form("userCancelled"));

        verify(paymentLogService).updatePaymentLogsForWebhook("ORDER-1", "EASEBUZZ", "FAILED", "inst-1");
    }

    @Test
    @DisplayName("a transaction of another site on the same Easebuzz account is ignored with 200")
    void foreignTransactionIsIgnored() {
        noLog();
        Map<String, String> form = form("success");
        form.remove("udf1");

        assertEquals(200, service.processWebHook(form).getStatusCode().value());
        verify(webHookService).updateWebHookStatus(eq("wh-1"), eq(WebHookStatus.IGNORED), anyString());
    }

    @Test
    @DisplayName("our transaction whose log is not saved yet is answered 503")
    void ourTransactionWithoutLogYetIsRetried() {
        noLog();
        assertEquals(503, service.processWebHook(form("success")).getStatusCode().value());
    }

    @Test
    @DisplayName("refund and test webhooks (no txnid) are ignored with 200")
    void noTxnIdIsIgnored() {
        assertEquals(200, service.processWebHook(Map.of("status", "1", "data", "{}")).getStatusCode().value());
        verify(paymentLogService, never()).matchWebhookOrder(any(), any());
    }

    @Test
    @DisplayName("return with a valid hash goes to the page the checkout asked for")
    void returnWithValidHashUsesRequestedPage() {
        Map<String, String> params = new HashMap<>();
        params.put("key", "KEY1");
        params.put("txnid", "ORDER-1");
        params.put("amount", "499.5");
        params.put("productinfo", "Physics batch 2026");
        params.put("firstname", "Asha Rao");
        params.put("email", "asha@example.com");
        params.put("udf1", "inst-1");
        params.put("udf2", UDF2);
        params.put("status", "success");
        params.put("hash", RESPONSE_HASH);

        ResponseEntity<Void> response = service.handleReturn(params);

        assertEquals(303, response.getStatusCode().value());
        assertEquals("https://learn.example.com/payment-result?orderId=ORDER-1&instituteId=inst-1&vendor=EASEBUZZ",
                response.getHeaders().getFirst("Location"));
        verify(paymentLogService, never()).updatePaymentLogsForWebhook(any(), any(), any(), any());
    }

    @Test
    @DisplayName("return with a bad hash never follows the page in the request")
    void returnWithBadHashUsesThePortal() {
        Map<String, String> params = new HashMap<>();
        params.put("txnid", "ORDER-1");
        params.put("udf1", "inst-1");
        params.put("udf2", EasebuzzPaymentManagerTestSupport.encode("https://evil.example.com/x"));
        params.put("status", "success");
        params.put("hash", "00");

        ResponseEntity<Void> response = service.handleReturn(params);

        assertEquals("https://learner.vacademy.io/payment-result?orderId=ORDER-1&instituteId=inst-1&vendor=EASEBUZZ",
                response.getHeaders().getFirst("Location"));
    }

    /** Base64url as the manager stores a return page in udf2. */
    static final class EasebuzzPaymentManagerTestSupport {
        static String encode(String url) {
            return java.util.Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(url.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }
}
