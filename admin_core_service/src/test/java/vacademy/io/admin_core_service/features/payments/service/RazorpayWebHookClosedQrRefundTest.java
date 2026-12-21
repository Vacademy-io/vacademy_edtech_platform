package vacademy.io.admin_core_service.features.payments.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.payments.enums.WebHookStatus;
import vacademy.io.admin_core_service.features.payments.service.ClosedCheckoutQrRefundService.Outcome;
import vacademy.io.admin_core_service.features.payments.service.ClosedCheckoutQrRefundService.Result;
import vacademy.io.admin_core_service.features.platform_billing.repository.PlatformPaymentRepository;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A webhook with no institute in its notes goes to the closed-checkout QR matcher first. */
class RazorpayWebHookClosedQrRefundTest {

    private static final String PAYLOAD = "{\"event\":\"refund.processed\",\"payload\":{\"payment\":{\"entity\":"
            + "{\"id\":\"pay_1\",\"order_id\":null,\"notes\":[]}},\"refund\":{\"entity\":{\"id\":\"rfnd_1\"}}}}";

    private RazorpayWebHookService service;
    private ClosedCheckoutQrRefundService matcher;
    private WebHookService webHooks;

    @BeforeEach
    void setUp() {
        service = new RazorpayWebHookService();
        matcher = mock(ClosedCheckoutQrRefundService.class);
        webHooks = mock(WebHookService.class);
        PlatformPaymentRepository platformPayments = mock(PlatformPaymentRepository.class);
        when(platformPayments.findByVendorOrderId(anyString())).thenReturn(Optional.empty());
        when(webHooks.saveWebhook(eq("RAZORPAY"), anyString(), eq(null))).thenReturn("wh-1");
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "platformPaymentRepository", platformPayments);
        ReflectionTestUtils.setField(service, "webHookService", webHooks);
        ReflectionTestUtils.setField(service, "closedCheckoutQrRefundService", matcher);
    }

    @Test
    void aRecordedRefundMarksTheWebhookProcessedAgainstTheOrder() {
        when(matcher.handle(PAYLOAD, "sig")).thenReturn(new Result(Outcome.RECORDED, "log-1"));

        ResponseEntity<String> answer = service.processWebHook(PAYLOAD, "sig");

        assertEquals(200, answer.getStatusCode().value());
        verify(webHooks).updateWebHook("wh-1", PAYLOAD, "log-1", "refund.processed");
        verify(webHooks).updateWebHookStatus("wh-1", WebHookStatus.PROCESSED, null);
    }

    @Test
    void anUnmatchedRefundSaysWhyItFailed() {
        when(matcher.handle(PAYLOAD, "sig")).thenReturn(new Result(Outcome.NO_ORDER, null));

        service.processWebHook(PAYLOAD, "sig");

        verify(webHooks).updateWebHookStatus("wh-1", WebHookStatus.FAILED,
                "QR payment after the checkout closed, refunded by Razorpay: no pending order of the payer found");
    }

    @Test
    void aMatcherErrorIsAFailureNotIgnored() {
        when(matcher.handle(PAYLOAD, "sig")).thenThrow(new IllegalStateException("db down"));

        ResponseEntity<String> answer = service.processWebHook(PAYLOAD, "sig");

        assertEquals(200, answer.getStatusCode().value());
        verify(webHooks).updateWebHookStatus(org.mockito.ArgumentMatchers.eq("wh-1"),
                org.mockito.ArgumentMatchers.eq(WebHookStatus.FAILED),
                org.mockito.ArgumentMatchers.startsWith("Closed-checkout QR refund not recorded"));
    }

    @Test
    void anyOtherEventWithNoInstituteIsIgnoredAsNotOurs() {
        when(matcher.handle(PAYLOAD, "sig")).thenReturn(new Result(Outcome.NOT_APPLICABLE, null));

        ResponseEntity<String> answer = service.processWebHook(PAYLOAD, "sig");

        assertEquals(200, answer.getStatusCode().value());
        verify(webHooks).updateWebHookStatus("wh-1", WebHookStatus.IGNORED,
                "Not a Vacademy checkout payment: no instituteId in notes (refund.processed)");
    }
}
