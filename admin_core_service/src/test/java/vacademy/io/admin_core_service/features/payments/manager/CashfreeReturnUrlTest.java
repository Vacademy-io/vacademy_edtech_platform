package vacademy.io.admin_core_service.features.payments.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;
import vacademy.io.admin_core_service.features.payments.util.LearnerPortalOriginResolver;
import vacademy.io.common.payment.dto.CashfreeRequestDTO;
import vacademy.io.common.payment.dto.PaymentInitiationRequestDTO;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Where Cashfree sends the learner after paying. */
class CashfreeReturnUrlTest {

    private static CashfreePaymentManager manager(String portalOrigin) {
        CashfreePaymentManager manager = new CashfreePaymentManager(WebClient.builder(), new ObjectMapper());
        LearnerPortalOriginResolver resolver = mock(LearnerPortalOriginResolver.class);
        when(resolver.resolve("inst-1")).thenReturn(portalOrigin);
        manager.setLearnerPortalOriginResolver(resolver);
        return manager;
    }

    @Test
    void blankReturnUrlGoesToTheInstitutePortalPaymentResultPage() {
        assertEquals("https://student.example.com/payment-result?orderId=log-1&instituteId=inst-1",
                manager("https://student.example.com").resolveReturnUrl("", "log-1", "inst-1"));
        assertEquals("https://student.example.com/payment-result?orderId=log-1&instituteId=inst-1",
                manager("https://student.example.com").resolveReturnUrl(null, "log-1", "inst-1"));
    }

    @Test
    void blankReturnUrlWithoutAPortalGoesToTheSharedLearnerPortal() {
        assertEquals("https://learner.vacademy.io/payment-result?orderId=log-1&instituteId=inst-1",
                manager(null).resolveReturnUrl("  ", "log-1", "inst-1"));
    }

    @Test
    void noResolverFallsBackToTheSharedLearnerPortal() {
        CashfreePaymentManager manager = new CashfreePaymentManager(WebClient.builder(), new ObjectMapper());
        assertEquals("https://learner.vacademy.io/payment-result?orderId=log-1&instituteId=inst-1",
                manager.resolveReturnUrl(null, "log-1", "inst-1"));
    }

    @Test
    void barePaymentResultPageGetsTheOrderParameters() {
        assertEquals("https://student.example.com/payment-result?orderId=log-1&instituteId=inst-1",
                manager(null).resolveReturnUrl("https://student.example.com/payment-result", "log-1", "inst-1"));
        assertEquals("https://student.example.com/payment-result?orderId=log-1&instituteId=inst-1",
                manager(null).resolveReturnUrl("https://student.example.com/payment-result/", "log-1", "inst-1"));
    }

    @Test
    void otherReturnUrlsAreKeptAsSent() {
        String invoice = "https://student.example.com/payment-result?source=invoice&instituteId=inst-1";
        assertEquals(invoice, manager(null).resolveReturnUrl(invoice, "log-1", "inst-1"));
        String withParams = "https://student.example.com/payment-result?orderId=log-1&instituteId=inst-1";
        assertEquals(withParams, manager(null).resolveReturnUrl(withParams, "log-1", "inst-1"));
        String subOrg = "https://student.example.com/sub-org-registration/payment-result";
        assertEquals(subOrg, manager(null).resolveReturnUrl(subOrg, "log-1", "inst-1"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void orderPayloadCarriesTheResolvedReturnUrl() {
        PaymentInitiationRequestDTO request = new PaymentInitiationRequestDTO();
        request.setOrderId("log-1");
        request.setInstituteId("inst-1");
        request.setAmount(499.0);
        request.setCurrency("INR");
        request.setCashfreeRequest(CashfreeRequestDTO.builder().returnUrl("").build());

        Map<String, Object> meta = (Map<String, Object>) manager("https://student.example.com")
                .buildOrderPayload(null, request).get("order_meta");

        assertEquals("https://student.example.com/payment-result?orderId=log-1&instituteId=inst-1",
                meta.get("return_url"));
    }
}
