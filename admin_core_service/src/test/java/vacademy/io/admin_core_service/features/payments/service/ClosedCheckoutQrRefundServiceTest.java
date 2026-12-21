package vacademy.io.admin_core_service.features.payments.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import vacademy.io.admin_core_service.features.institute.entity.InstitutePaymentGatewayMapping;
import vacademy.io.admin_core_service.features.institute.repository.InstitutePaymentGatewayMappingRepository;
import vacademy.io.admin_core_service.features.payments.service.ClosedCheckoutQrRefundService.Outcome;
import vacademy.io.admin_core_service.features.payments.service.ClosedCheckoutQrRefundService.Result;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository.PendingRazorpayLogRow;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A UPI payment on the QR of a closed Razorpay checkout is refunded by Razorpay and carries no
 * order: it is written onto the payer's pending order for the admin, and nothing else changes.
 */
class ClosedCheckoutQrRefundServiceTest {

    private static final String SECRET_A = "secret-a";
    private static final String SECRET_B = "secret-b";
    private static final ObjectMapper JSON = new ObjectMapper();

    private InstitutePaymentGatewayMappingRepository mappings;
    private PaymentLogRepository logs;
    private ClosedCheckoutQrRefundService service;

    @BeforeEach
    void setUp() {
        mappings = mock(InstitutePaymentGatewayMappingRepository.class);
        logs = mock(PaymentLogRepository.class);
        service = new ClosedCheckoutQrRefundService(mappings, logs, JSON);
        when(mappings.findAllByVendorAndStatusIn(any(), any())).thenReturn(List.of(
                mapping("inst-a", SECRET_A), mapping("inst-b", SECRET_B)));
    }

    private static InstitutePaymentGatewayMapping mapping(String instituteId, String secret) {
        InstitutePaymentGatewayMapping m = new InstitutePaymentGatewayMapping();
        m.setInstituteId(instituteId);
        m.setVendor("RAZORPAY");
        m.setStatus("ACTIVE");
        m.setPaymentGatewaySpecificData("{\"apiKey\":\"k\",\"webhookSecret\":\"" + secret + "\"}");
        return m;
    }

    private static String refundEvent(String event, String orderId, String refundStatus, String reason) {
        return "{\"entity\":\"event\",\"event\":\"" + event + "\",\"payload\":{"
                + "\"payment\":{\"entity\":{\"id\":\"pay_T1\",\"amount\":2500,\"currency\":\"INR\","
                + "\"status\":\"refunded\",\"order_id\":" + (orderId == null ? "null" : "\"" + orderId + "\"")
                + ",\"method\":\"upi\",\"vpa\":\"9000000001@bank\",\"email\":null,\"contact\":null,"
                + "\"notes\":[],\"description\":\"QRv2 Payment\",\"acquirer_data\":{\"rrn\":\"600000000001\"},"
                + "\"created_at\":1797734329},\"refund\":null},"
                + "\"refund\":{\"entity\":{\"id\":\"rfnd_T1\",\"amount\":2500,\"status\":\"" + refundStatus + "\","
                + "\"notes\":{\"refund_reason\":\"" + reason + "\"},\"created_at\":1797734362}}}}";
    }

    private static String qrClosed(String event, String refundStatus) {
        return refundEvent(event, null, refundStatus, "The checkout order associated to the QR is closed");
    }

    private static String sign(String payload, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    private static PendingRazorpayLogRow row(String id, double amount, String instituteId, String groupId) {
        return new PendingRazorpayLogRow() {
            public String getId() { return id; }
            public Double getPaymentAmount() { return amount; }
            public String getPaymentSpecificData() {
                return "{\"originalRequest\":{\"institute_id\":\"" + instituteId + "\"}}";
            }
            public String getPaymentGroupId() { return groupId; }
        };
    }

    private static PaymentLog log(String id, String data) {
        PaymentLog p = new PaymentLog();
        p.setId(id);
        p.setPaymentSpecificData(data);
        return p;
    }

    @Test
    void onlyARefundForAClosedCheckoutQrWithNoOrderIsApplicable() throws Exception {
        assertTrue(ClosedCheckoutQrRefundService.isClosedCheckoutQrRefund(
                JSON.readTree(qrClosed("refund.processed", "processed"))));
        assertFalse(ClosedCheckoutQrRefundService.isClosedCheckoutQrRefund(
                JSON.readTree(refundEvent("refund.processed", "order_X", "processed",
                        "The checkout order associated to the QR is closed"))));
        assertFalse(ClosedCheckoutQrRefundService.isClosedCheckoutQrRefund(
                JSON.readTree(refundEvent("refund.processed", null, "processed", "Customer asked"))));
        assertFalse(ClosedCheckoutQrRefundService.isClosedCheckoutQrRefund(
                JSON.readTree("{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":"
                        + "{\"id\":\"pay_1\",\"description\":\"QRv2 Payment\",\"notes\":[]}}}}")));
    }

    @Test
    void theMobileNumberComesFromANumericUpiIdOrTheContact() throws Exception {
        JsonNode upi = JSON.readTree("{\"vpa\":\"9000000001@bank\"}");
        assertEquals(Set.of("9000000001", "919000000001", "+919000000001"),
                ClosedCheckoutQrRefundService.phonesOf(upi));
        JsonNode contact = JSON.readTree("{\"contact\":\"+919000000002\",\"vpa\":\"some.name@bank\"}");
        assertEquals(Set.of("9000000002", "919000000002", "+919000000002"),
                ClosedCheckoutQrRefundService.phonesOf(contact));
        assertTrue(ClosedCheckoutQrRefundService.phonesOf(JSON.readTree("{\"vpa\":\"9000000001-2@bank\"}")).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aPaymentWithNoEmailAsksWithAPlaceholderPostgresAccepts() throws Exception {
        String payload = qrClosed("refund.processed", "processed");
        when(logs.findPendingRazorpayLogsOfStudents(anyCollection(), anyCollection(), any(), any()))
                .thenReturn(List.of());

        service.handle(payload, sign(payload, SECRET_A));

        ArgumentCaptor<java.util.Collection<String>> phones = ArgumentCaptor.forClass(java.util.Collection.class);
        ArgumentCaptor<java.util.Collection<String>> emails = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(logs).findPendingRazorpayLogsOfStudents(phones.capture(), emails.capture(), any(), any());
        assertTrue(phones.getValue().contains("919000000001"));
        assertEquals(Set.of(ClosedCheckoutQrRefundService.NO_VALUE), Set.copyOf(emails.getValue()));
        assertFalse(ClosedCheckoutQrRefundService.NO_VALUE.contains("\u0000"), "Postgres text cannot hold NUL");
    }

    @Test
    void aSignedRefundIsWrittenOnEveryRowOfThePayersPendingOrder() throws Exception {
        String payload = qrClosed("refund.processed", "processed");
        when(logs.findPendingRazorpayLogsOfStudents(anyCollection(), anyCollection(), any(), any()))
                .thenReturn(List.of(row("log-child", 25.0, "inst-a", "grp-1")));
        when(logs.findIdsByPaymentGroupId("grp-1")).thenReturn(List.of("log-parent", "log-child"));
        PaymentLog parent = log("log-parent", "{\"originalRequest\":{\"amount\":25.0},\"childPaymentLogIds\":[\"log-child\"]}");
        PaymentLog child = log("log-child", "{\"response\":{\"message\":\"x\"}}");
        when(logs.findAllById(List.of("log-parent", "log-child"))).thenReturn(List.of(parent, child));

        Result result = service.handle(payload, sign(payload, SECRET_A));

        assertEquals(Outcome.RECORDED, result.outcome());
        assertEquals("log-child", result.paymentLogId());
        verify(logs).lockIdsInOrder(List.of("log-parent", "log-child"));
        JsonNode written = JSON.readTree(parent.getPaymentSpecificData());
        assertEquals(25.0, written.path("originalRequest").path("amount").asDouble(), "existing keys kept");
        JsonNode entry = written.path(ClosedCheckoutQrRefundService.DATA_KEY).get(0);
        assertEquals("pay_T1", entry.path("payment_id").asText());
        assertEquals("600000000001", entry.path("utr").asText());
        assertEquals("rfnd_T1", entry.path("refund_id").asText());
        assertEquals("processed", entry.path("refund_status").asText());
        assertEquals(25.0, entry.path("amount").asDouble());
        assertTrue(child.getPaymentSpecificData().contains("rfnd_T1"));
        verify(logs).save(parent);
        verify(logs).save(child);
    }

    @Test
    void theOrderMustBelongToAnInstituteWhoseSecretSignedTheEvent() throws Exception {
        String payload = qrClosed("refund.created", "processed");
        when(logs.findPendingRazorpayLogsOfStudents(anyCollection(), anyCollection(), any(), any()))
                .thenReturn(List.of(row("log-b", 25.0, "inst-b", null)));

        Result result = service.handle(payload, sign(payload, SECRET_A));

        assertEquals(Outcome.NO_ORDER, result.outcome());
        verify(logs, never()).save(any());
    }

    @Test
    void aSignatureNoInstituteMadeFindsNoInstitute() throws Exception {
        String payload = qrClosed("refund.processed", "processed");

        Result result = service.handle(payload, sign(payload, "someone-else"));

        assertEquals(Outcome.NO_INSTITUTE, result.outcome());
        verify(logs, never()).findPendingRazorpayLogsOfStudents(anyCollection(), anyCollection(), any(), any());
    }

    @Test
    void aDifferentAmountIsNotTheOrder() throws Exception {
        String payload = qrClosed("refund.processed", "processed");
        when(logs.findPendingRazorpayLogsOfStudents(anyCollection(), anyCollection(), any(), any()))
                .thenReturn(List.of(row("log-a", 50.0, "inst-a", null)));

        assertEquals(Outcome.NO_ORDER, service.handle(payload, sign(payload, SECRET_A)).outcome());
    }

    @Test
    void aReprocessWithNoSignatureLetsTheLearnerMatchDecide() {
        String payload = qrClosed("refund.processed", "processed");
        when(logs.findPendingRazorpayLogsOfStudents(anyCollection(), anyCollection(), any(), any()))
                .thenReturn(List.of(row("log-b", 25.0, "inst-b", null)));
        when(logs.findAllById(List.of("log-b"))).thenReturn(List.of(log("log-b", null)));

        Result result = service.handle(payload, null);

        assertEquals(Outcome.RECORDED, result.outcome());
        assertEquals("log-b", result.paymentLogId());
    }

    @Test
    void onlyAProcessedRefundCountsAsConfirmed() throws Exception {
        Map<String, Object> processed = ClosedCheckoutQrRefundService.entryOf(
                JSON.readTree(qrClosed("refund.processed", "processed")).path("payload").path("payment").path("entity"),
                JSON.readTree(qrClosed("refund.processed", "processed")).path("payload").path("refund").path("entity"));
        Map<String, Object> created = ClosedCheckoutQrRefundService.entryOf(
                JSON.readTree(qrClosed("refund.created", "created")).path("payload").path("payment").path("entity"),
                JSON.readTree(qrClosed("refund.created", "created")).path("payload").path("refund").path("entity"));

        String stored = service.withEntry("{\"originalRequest\":{}}", processed);
        assertTrue(ClosedCheckoutQrRefundService.hasProcessedRefund(stored));
        // The listing SQL looks for this exact text, so the stored JSON must carry it unspaced.
        assertTrue(stored.contains("\"refund_status\":\"processed\""));
        assertFalse(ClosedCheckoutQrRefundService.hasProcessedRefund(service.withEntry(null, created)));
        assertFalse(ClosedCheckoutQrRefundService.hasProcessedRefund("{\"originalRequest\":{}}"));
        assertFalse(ClosedCheckoutQrRefundService.hasProcessedRefund("closed_checkout_qr_payments{"));
        assertFalse(ClosedCheckoutQrRefundService.hasProcessedRefund(null));
    }

    @Test
    void otherEventsAreLeftToTheCaller() {
        assertEquals(Outcome.NOT_APPLICABLE, service.handle("{\"event\":\"payment.downtime.started\"}", "x").outcome());
        assertEquals(Outcome.NOT_APPLICABLE, service.handle("not json", "x").outcome());
    }

    @Test
    void aLaterCreatedEventNeverMovesAProcessedRefundBack() throws Exception {
        Map<String, Object> processed = ClosedCheckoutQrRefundService.entryOf(
                JSON.readTree(qrClosed("refund.processed", "processed")).path("payload").path("payment").path("entity"),
                JSON.readTree(qrClosed("refund.processed", "processed")).path("payload").path("refund").path("entity"));
        Map<String, Object> created = ClosedCheckoutQrRefundService.entryOf(
                JSON.readTree(qrClosed("refund.created", "created")).path("payload").path("payment").path("entity"),
                JSON.readTree(qrClosed("refund.created", "created")).path("payload").path("refund").path("entity"));

        String once = service.withEntry(null, processed);
        String twice = service.withEntry(once, created);

        JsonNode list = JSON.readTree(twice).path(ClosedCheckoutQrRefundService.DATA_KEY);
        assertEquals(1, list.size());
        assertEquals("processed", list.get(0).path("refund_status").asText());
        assertNull(service.withEntry("[1,2]", processed), "a stored value that is not an object is left alone");
    }
}
