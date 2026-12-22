package vacademy.io.admin_core_service.features.payments.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.exceptions.VacademyException;
import vacademy.io.common.payment.dto.EasebuzzRequestDTO;
import vacademy.io.common.payment.dto.PaymentInitiationRequestDTO;
import vacademy.io.common.payment.dto.PaymentResponseDTO;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Easebuzz initiate, hashes, return address and the transaction read-back. Hashes were computed outside Java. */
class EasebuzzPaymentManagerTest {

    private static final Map<String, Object> TEST_CONFIG = Map.of(
            "merchantKey", "KEY1", "saltKey", "SALT1", "environment", "test");
    private static final Map<String, Object> PROD_CONFIG = Map.of("merchantKey", "KEY1", "saltKey", "SALT1");

    private static final String RETURN_URL =
            "https://learn.example.com/payment-result?orderId=ORDER-1&instituteId=inst-1&vendor=EASEBUZZ";
    private static final String UDF2 = "aHR0cHM6Ly9sZWFybi5leGFtcGxlLmNvbS9wYXltZW50LXJlc3VsdD9vcmRlcklkPU9SREVSLTEm"
            + "aW5zdGl0dXRlSWQ9aW5zdC0xJnZlbmRvcj1FQVNFQlVaWg";
    private static final String REQUEST_HASH = "d8ee13d6ddf01544c31ff8753d3c4ed694b37ddbfe14e33b81dad95365125204"
            + "ce3af42e45dc4a1d596299cd5d00ba50ae731c4d14fd8511a4e243adff6eeabe";
    private static final String RESPONSE_HASH = "b2fc0fa8aab699f34506126d4aa984302f77fc0d15013a43ef17b8b79cecba46"
            + "6185e68bc946e8076fba3fa94f0104ef5a673d1fd3f638eb6a25290c098c3865";
    private static final String STATUS_HASH = "38d41f94e14a20da32406055060a6fe61820af56288b8d76cdc387c1a640a906"
            + "f9d890d3401881ff807001a3ff38ebf02d8441de48dd6e9a93360672567af2cb";

    private static EasebuzzPaymentManager manager(String body, AtomicReference<ClientRequest> seen) {
        WebClient.Builder builder = WebClient.builder().exchangeFunction(request -> {
            seen.set(request);
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json")
                    .body(body)
                    .build());
        });
        EasebuzzPaymentManager manager = new EasebuzzPaymentManager(builder, new ObjectMapper());
        manager.setPaymentWebhookBaseUrl("https://backend.example.com/");
        return manager;
    }

    private static UserDTO user() {
        UserDTO user = new UserDTO();
        user.setId("user-1");
        user.setFullName("Asha Rao");
        user.setEmail("asha@example.com");
        user.setMobileNumber("+91 98765-43210");
        return user;
    }

    private static PaymentInitiationRequestDTO request() {
        PaymentInitiationRequestDTO request = new PaymentInitiationRequestDTO();
        request.setOrderId("ORDER-1");
        request.setAmount(499.5);
        request.setCurrency("INR");
        request.setInstituteId("inst-1");
        request.setDescription("Physics: batch (2026)");
        request.setEasebuzzRequest(EasebuzzRequestDTO.builder()
                .returnUrl("https://learn.example.com/payment-result").build());
        return request;
    }

    @Test
    @DisplayName("the initiate form carries cleaned values and the hash of exactly those values")
    void buildsInitiateForm() {
        EasebuzzPaymentManager manager = manager("{}", new AtomicReference<>());

        Map<String, String> form = manager.buildInitiateForm(user(), request(),
                EasebuzzPaymentManager.credentials(TEST_CONFIG));

        assertEquals("KEY1", form.get("key"));
        assertEquals("ORDER-1", form.get("txnid"));
        assertEquals("499.50", form.get("amount"));
        assertEquals("Physics batch 2026", form.get("productinfo"));
        assertEquals("Asha Rao", form.get("firstname"));
        assertEquals("919876543210", form.get("phone"));
        assertEquals("asha@example.com", form.get("email"));
        assertEquals("https://backend.example.com/admin-core-service/payments/webhook/callback/easebuzz/return",
                form.get("surl"));
        assertEquals(form.get("surl"), form.get("furl"));
        assertEquals("inst-1", form.get("udf1"));
        assertEquals(UDF2, form.get("udf2"));
        assertEquals(RETURN_URL, EasebuzzPaymentManager.decodeReturnUrl(form.get("udf2")));
        assertEquals(REQUEST_HASH, form.get("hash"));
    }

    @Test
    @DisplayName("a long return page continues in udf3 and is read back whole; a far too long one is dropped")
    void longReturnPageSpansTwoFields() {
        EasebuzzPaymentManager manager = manager("{}", new AtomicReference<>());
        String page = "https://partners.example.com/sub-org-registration/payment-result"
                + "?instituteId=0b1f8a52-6c1d-4a39-9d3e-5f2a7c8e9b10&code=PARTNER-2026"
                + "&registrationId=7d2c9e41-3b5a-4f60-8a1c-2e9d4b6f7a83";
        PaymentInitiationRequestDTO request = request();
        request.setInstituteId("0b1f8a52-6c1d-4a39-9d3e-5f2a7c8e9b10");
        request.setOrderId("4e7a1c93-8d2b-4f65-b0a7-6c3e9d1f2a58");
        request.setEasebuzzRequest(EasebuzzRequestDTO.builder().returnUrl(page).build());

        Map<String, String> form = manager.buildInitiateForm(user(), request,
                EasebuzzPaymentManager.credentials(TEST_CONFIG));

        assertEquals(300, form.get("udf2").length());
        assertTrue(form.get("udf3").length() > 0 && form.get("udf3").length() <= 300);
        assertEquals(page + "&orderId=4e7a1c93-8d2b-4f65-b0a7-6c3e9d1f2a58&vendor=EASEBUZZ",
                EasebuzzPaymentManager.returnUrlFrom(form));
        assertEquals(EasebuzzPaymentManager.requestHash(form, "SALT1"), form.get("hash"));

        request.setEasebuzzRequest(EasebuzzRequestDTO.builder()
                .returnUrl("https://learn.example.com/x?pad=" + "a".repeat(500)).build());
        Map<String, String> tooLong = manager.buildInitiateForm(user(), request,
                EasebuzzPaymentManager.credentials(TEST_CONFIG));
        assertEquals("", tooLong.get("udf2"));
        assertNull(tooLong.get("udf3"));
        assertNull(EasebuzzPaymentManager.returnUrlFrom(tooLong));
    }

    @Test
    @DisplayName("a name in another script and a missing phone still give a form Easebuzz accepts")
    void fallsBackForNameAndPhone() {
        UserDTO user = user();
        user.setFullName("आशा राव");
        user.setMobileNumber("12");
        Map<String, String> form = manager("{}", new AtomicReference<>()).buildInitiateForm(user, request(),
                EasebuzzPaymentManager.credentials(TEST_CONFIG));
        assertEquals("Learner", form.get("firstname"));
        assertEquals(EasebuzzPaymentManager.PLACEHOLDER_PHONE, form.get("phone"));
    }

    @Test
    @DisplayName("initiate posts to the environment's host and returns the hosted page link")
    void initiatesPayment() {
        AtomicReference<ClientRequest> seen = new AtomicReference<>();
        PaymentResponseDTO response = manager("{\"status\":1,\"data\":\"abc123\"}", seen)
                .initiatePayment(user(), request(), TEST_CONFIG);

        assertEquals("https://testpay.easebuzz.in/payment/initiateLink", seen.get().url().toString());
        assertEquals("https://testpay.easebuzz.in/pay/abc123", response.getResponseData().get("redirectUrl"));
        assertEquals("PAYMENT_PENDING", response.getResponseData().get("paymentStatus"));
        assertEquals("ORDER-1", response.getOrderId());

        PaymentResponseDTO prod = manager("{\"status\":1,\"data\":\"abc123\"}", seen)
                .initiatePayment(user(), request(), PROD_CONFIG);
        assertEquals("https://pay.easebuzz.in/pay/abc123", prod.getResponseData().get("redirectUrl"));
    }

    @Test
    @DisplayName("a refusal from Easebuzz is reported with its reason")
    void reportsRefusal() {
        VacademyException e = assertThrows(VacademyException.class, () -> manager(
                "{\"status\":0,\"error_desc\":\"Invalid merchant key.\",\"data\":\"Parameter validation failed\"}",
                new AtomicReference<>()).initiatePayment(user(), request(), TEST_CONFIG));
        assertTrue(e.getMessage().contains("Invalid merchant key."));
    }

    @Test
    @DisplayName("only INR and a positive amount are accepted")
    void rejectsOtherCurrencies() {
        PaymentInitiationRequestDTO usd = request();
        usd.setCurrency("USD");
        assertThrows(VacademyException.class,
                () -> manager("{}", new AtomicReference<>()).initiatePayment(user(), usd, TEST_CONFIG));
        PaymentInitiationRequestDTO zero = request();
        zero.setAmount(0d);
        assertThrows(VacademyException.class,
                () -> manager("{}", new AtomicReference<>()).initiatePayment(user(), zero, TEST_CONFIG));
    }

    @Test
    @DisplayName("the response hash is checked in Easebuzz's reverse order")
    void checksResponseHash() {
        Map<String, String> params = new HashMap<>();
        params.put("key", "KEY1");
        params.put("txnid", "ORDER-1");
        params.put("amount", "499.5");
        params.put("productinfo", "Physics batch 2026");
        params.put("firstname", "Asha Rao");
        params.put("email", "asha@example.com");
        params.put("udf1", "inst-1");
        params.put("udf2", UDF2);
        params.put("udf3", "");
        params.put("status", "success");
        params.put("hash", RESPONSE_HASH);
        assertTrue(EasebuzzPaymentManager.responseHashMatches(params, "SALT1"));

        params.put("status", "failure");
        assertFalse(EasebuzzPaymentManager.responseHashMatches(params, "SALT1"));
        params.put("status", "success");
        assertFalse(EasebuzzPaymentManager.responseHashMatches(params, "OTHER"));
        params.remove("hash");
        assertFalse(EasebuzzPaymentManager.responseHashMatches(params, "SALT1"));
    }

    @Test
    @DisplayName("the return page gets the order, institute and vendor once; other schemes are refused")
    void resolvesReturnUrl() {
        EasebuzzPaymentManager manager = manager("{}", new AtomicReference<>());
        assertEquals(RETURN_URL,
                manager.resolveReturnUrl("https://learn.example.com/payment-result", "ORDER-1", "inst-1"));
        assertEquals("https://learn.example.com/x?source=invoice&orderId=O1&instituteId=i&vendor=EASEBUZZ",
                manager.resolveReturnUrl("https://learn.example.com/x?source=invoice&orderId=O1", "ORDER-1", "i"));
        assertEquals("https://learner.vacademy.io/payment-result?orderId=ORDER-1&instituteId=inst-1&vendor=EASEBUZZ",
                manager.resolveReturnUrl("javascript:alert(1)", "ORDER-1", "inst-1"));
        assertNull(EasebuzzPaymentManager.decodeReturnUrl("not base64 !!"));
        assertNull(EasebuzzPaymentManager.decodeReturnUrl(
                EasebuzzPaymentManager.encodeReturnUrl("javascript:alert(1)")));
    }

    @Test
    @DisplayName("the transaction read-back posts key, txnid and hash and prefers a successful attempt")
    void fetchesTransaction() {
        AtomicReference<ClientRequest> seen = new AtomicReference<>();
        EasebuzzPaymentManager manager = manager("{\"status\":true,\"msg\":["
                + "{\"txnid\":\"ORDER-1\",\"status\":\"failure\",\"amount\":\"499.5\",\"easepayid\":\"E1\"},"
                + "{\"txnid\":\"ORDER-1\",\"status\":\"success\",\"amount\":\"499.5\",\"easepayid\":\"E2\",\"mode\":\"UPI\"}]}",
                seen);

        EasebuzzPaymentManager.EasebuzzTransaction txn = manager.fetchTransaction("ORDER-1", TEST_CONFIG);

        assertEquals("https://testdashboard.easebuzz.in/transaction/v2.1/retrieve", seen.get().url().toString());
        assertEquals("success", txn.status());
        assertEquals("E2", txn.easepayId());
        assertEquals(0, new BigDecimal("499.5").compareTo(txn.amount()));
        assertEquals(STATUS_HASH, EasebuzzPaymentManager.sha512("KEY1|ORDER-1|SALT1"));
    }

    @Test
    @DisplayName("an unknown transaction or a refused call is an error, not 'unpaid'")
    void unknownTransactionThrows() {
        assertThrows(VacademyException.class, () -> manager(
                "{\"status\":false,\"msg\":\"Transaction not found\"}", new AtomicReference<>())
                .fetchTransaction("ORDER-1", TEST_CONFIG));
        assertThrows(VacademyException.class, () -> manager(
                "{\"status\":true,\"msg\":[{\"txnid\":\"OTHER\",\"status\":\"success\",\"amount\":\"1\"}]}",
                new AtomicReference<>()).fetchTransaction("ORDER-1", TEST_CONFIG));
    }
}
