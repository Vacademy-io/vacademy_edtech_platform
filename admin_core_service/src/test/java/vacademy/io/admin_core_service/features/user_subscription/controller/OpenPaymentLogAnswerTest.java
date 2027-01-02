package vacademy.io.admin_core_service.features.user_subscription.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsAnswer;
import vacademy.io.admin_core_service.core.security.OpenExtraFieldsReaders;
import vacademy.io.admin_core_service.features.user_subscription.dto.PaymentLogDTO;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What the route that answers one payment by its id without sign-in sends, for each value of
 * {@code open.extra-fields.answer}.
 */
class OpenPaymentLogAnswerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String GATEWAY = "pay-1";
    private static final String RECORDED_BY_STAFF = "pay-2";
    private static final String JUST_STARTED = "pay-3";
    private static final String NOTHING_FILLED = "pay-4";

    /**
     * What the pages that wait for a payment read: the step after an enrolment and the payment
     * result page ({@code payment_status}, {@code status}, {@code payment_amount},
     * {@code currency}), the instalment payment and the cart ({@code payment_status},
     * {@code status}). The id is answered with them.
     */
    private static final List<String> READ_BY_THE_PAGES =
            List.of("id", "payment_status", "status", "payment_amount", "currency");

    /** The switch the route is given; a test sets its value. */
    private final OpenExtraFieldsAnswer extraFields = new OpenExtraFieldsAnswer();

    private PaymentLogRepository repository;
    /** The service the route calls; it is the same code with either value. */
    private PaymentLogService service;
    private OpenPaymentLogController controller;

    @BeforeEach
    void setUp() {
        repository = mock(PaymentLogRepository.class);
        service = new PaymentLogService();
        ReflectionTestUtils.setField(service, "paymentLogRepository", repository);
        controller = OpenExtraFieldsReaders.built(OpenPaymentLogController.class, extraFields, service);

        for (PaymentLog payment : List.of(gatewayPayment(), paymentRecordedByStaff(), paymentJustStarted(),
                paymentWithNothingFilled())) {
            when(repository.findById(payment.getId())).thenReturn(Optional.of(payment));
        }
    }

    /** A payment made through a gateway, for a centre, stored as one of a group. */
    private static PaymentLog gatewayPayment() {
        PaymentLog payment = new PaymentLog();
        payment.setId(GATEWAY);
        payment.setStatus("ACTIVE");
        payment.setPaymentStatus("PAID");
        payment.setUserId("user-1");
        payment.setVendor("RAZORPAY");
        payment.setVendorId("order_sample1");
        payment.setDate(Date.from(Instant.parse("2026-11-02T00:00:00Z")));
        payment.setCreatedAt(LocalDateTime.of(2026, 11, 2, 9, 30, 15));
        payment.setCurrency("INR");
        payment.setPaymentAmount(1500.5);
        payment.setPaymentSpecificData("{\"response\":{\"response_data\":{\"transactionId\":\"txn_sample1\"}},"
                + "\"originalRequest\":{\"order_id\":\"" + GATEWAY + "\",\"email\":\"alex.sample@example.com\"}}");
        payment.setTrackingId("track-1");
        payment.setTrackingSource("carrier-1");
        payment.setOrderStatus("SHIPPED");
        payment.setPaymentGroupId("group-1");
        payment.setSubOrgId("centre-1");
        return payment;
    }

    /** A payment a staff member recorded by hand, with how it was paid. */
    private static PaymentLog paymentRecordedByStaff() {
        PaymentLog payment = new PaymentLog();
        payment.setId(RECORDED_BY_STAFF);
        payment.setStatus("ACTIVE");
        payment.setPaymentStatus("PAID");
        payment.setUserId("user-2");
        payment.setVendor("OFFLINE");
        payment.setDate(Date.from(Instant.parse("2026-11-03T00:00:00Z")));
        payment.setCreatedAt(LocalDateTime.of(2026, 11, 3, 14, 5, 0));
        payment.setCurrency("INR");
        payment.setPaymentAmount(900.0);
        payment.setPaymentMode("UPI");
        payment.setPaymentSubMode("WALLET_A");
        payment.setPaymentReference("REF778899");
        payment.setPaymentDetailsJson("{\"notes\":\"paid at the desk\"}");
        payment.setRecordedByUserId("staff-1");
        return payment;
    }

    /** A payment the gateway has not confirmed yet. */
    private static PaymentLog paymentJustStarted() {
        PaymentLog payment = new PaymentLog();
        payment.setId(JUST_STARTED);
        payment.setStatus("INITIATED");
        payment.setPaymentStatus("PAYMENT_PENDING");
        payment.setUserId("user-3");
        payment.setVendor("STRIPE");
        payment.setCreatedAt(LocalDateTime.of(2026, 11, 4, 8, 0, 0));
        payment.setCurrency("USD");
        payment.setPaymentAmount(250.0);
        payment.setPaymentSpecificData("{\"originalRequest\":{\"order_id\":\"order-3\"}}");
        return payment;
    }

    /** A payment in which nothing but its id was filled. */
    private static PaymentLog paymentWithNothingFilled() {
        PaymentLog payment = new PaymentLog();
        payment.setId(NOTHING_FILLED);
        return payment;
    }

    private static PaymentLog payment(String id) {
        return switch (id) {
            case GATEWAY -> gatewayPayment();
            case RECORDED_BY_STAFF -> paymentRecordedByStaff();
            case JUST_STARTED -> paymentJustStarted();
            default -> paymentWithNothingFilled();
        };
    }

    private static List<String> everyPayment() {
        return List.of(GATEWAY, RECORDED_BY_STAFF, JUST_STARTED, NOTHING_FILLED);
    }

    private void value(String value) {
        OpenExtraFieldsReaders.set(extraFields, value);
    }

    /** The payment as the route writes it out, with the switch on {@code value}. */
    private String answer(String id, String value) throws Exception {
        value(value);
        return JSON.writeValueAsString(controller.getPaymentLog(id).getBody());
    }

    /**
     * The payment with every field the route answers: as the service maps the stored payment,
     * without how a payment recorded by hand was paid.
     */
    private static String withEveryField(String id) throws Exception {
        PaymentLogDTO dto = payment(id).mapToDTO();
        dto.setPaymentSubMode(null);
        dto.setPaymentReference(null);
        dto.setPaymentDetailsJson(null);
        dto.setRecordedByUserId(null);
        return JSON.writeValueAsString(dto);
    }

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    /** {@code whole} with only what the pages read; every other field as in a payment in which it was never filled. */
    private static JsonNode onlyWhatThePagesRead(JsonNode whole) {
        ObjectNode expected = JSON.valueToTree(new PaymentLogDTO());
        READ_BY_THE_PAGES.forEach(read -> expected.set(read, whole.get(read)));
        return expected;
    }

    private static List<String> keys(JsonNode answer) {
        List<String> keys = new ArrayList<>();
        answer.fieldNames().forEachRemaining(keys::add);
        return keys;
    }

    @Test
    @DisplayName("with no value set, every payment is answered with every field")
    void answersAreUnchangedWithNoValueSet() throws Exception {
        for (String id : everyPayment()) {
            assertEquals(withEveryField(id), JSON.writeValueAsString(controller.getPaymentLog(id).getBody()), id);
        }

        // The same for a controller that is built with nothing handed to it but its service.
        OpenPaymentLogController direct = new OpenPaymentLogController();
        ReflectionTestUtils.setField(direct, "paymentLogService", service);
        for (String id : everyPayment()) {
            assertEquals(withEveryField(id), JSON.writeValueAsString(direct.getPaymentLog(id).getBody()), id);
        }
    }

    @Test
    @DisplayName("full: every payment is answered with every field, key for key")
    void fullAnswer() throws Exception {
        for (String id : everyPayment()) {
            assertEquals(withEveryField(id), answer(id, "full"), id);
        }

        long day = Instant.parse("2026-11-03T00:00:00Z").toEpochMilli();
        long created = Instant.parse("2026-11-03T14:05:00Z").toEpochMilli();
        String recordedByStaff = "{\"id\":\"pay-2\",\"status\":\"ACTIVE\",\"payment_status\":\"PAID\","
                + "\"user_id\":\"user-2\",\"vendor\":\"OFFLINE\",\"vendor_id\":null,\"date\":" + day + ","
                + "\"created_at\":" + created + ",\"currency\":\"INR\",\"payment_specific_data\":null,"
                + "\"payment_amount\":900.0,\"transaction_id\":\"REF778899\",\"tracking_id\":null,"
                + "\"tracking_source\":null,\"order_status\":null,\"payment_mode\":\"UPI\","
                + "\"payment_sub_mode\":null,\"payment_reference\":null,\"payment_details_json\":null,"
                + "\"recorded_by_user_id\":null,\"payment_group_id\":null}";
        assertEquals(json(recordedByStaff), json(answer(RECORDED_BY_STAFF, "full")));

        JsonNode gateway = json(answer(GATEWAY, "full"));
        assertEquals("user-1", gateway.get("user_id").asText());
        assertEquals("RAZORPAY", gateway.get("vendor").asText());
        assertEquals("order_sample1", gateway.get("vendor_id").asText());
        assertEquals("txn_sample1", gateway.get("transaction_id").asText());
        assertEquals("track-1", gateway.get("tracking_id").asText());
        assertEquals("carrier-1", gateway.get("tracking_source").asText());
        assertEquals("SHIPPED", gateway.get("order_status").asText());
        assertEquals("group-1", gateway.get("payment_group_id").asText());
        assertEquals("centre-1", gateway.get("sub_org_id").asText());
        assertEquals(Instant.parse("2026-11-02T09:30:15Z").toEpochMilli(), gateway.get("created_at").asLong());
    }

    @Test
    @DisplayName("minimal: the id, both statuses, the amount and the currency; every other field as never filled")
    void minimalAnswer() throws Exception {
        for (String id : everyPayment()) {
            JsonNode full = json(answer(id, "full"));
            JsonNode minimal = json(answer(id, "minimal"));

            assertEquals(onlyWhatThePagesRead(full), minimal, id);
            // What the pages read is the same with either value.
            for (String read : READ_BY_THE_PAGES) {
                assertEquals(full.get(read), minimal.get(read), id + " " + read);
            }
            // The keys are those of a payment in which nothing was filled: none new, in the same order.
            assertEquals(keys(JSON.valueToTree(new PaymentLogDTO())), keys(minimal), id);
            assertTrue(keys(full).containsAll(keys(minimal)), id);
        }

        String gateway = "{\"id\":\"pay-1\",\"status\":\"ACTIVE\",\"payment_status\":\"PAID\",\"user_id\":null,"
                + "\"vendor\":null,\"vendor_id\":null,\"date\":null,\"created_at\":null,\"currency\":\"INR\","
                + "\"payment_specific_data\":null,\"payment_amount\":1500.5,\"transaction_id\":null,"
                + "\"tracking_id\":null,\"tracking_source\":null,\"order_status\":null,\"payment_mode\":null,"
                + "\"payment_sub_mode\":null,\"payment_reference\":null,\"payment_details_json\":null,"
                + "\"recorded_by_user_id\":null,\"payment_group_id\":null}";
        assertEquals(json(gateway), json(answer(GATEWAY, "minimal")));
    }

    @Test
    @DisplayName("minimal: nothing about the payer, the gateway, the delivery or the centre is in the answer")
    void minimalLeavesOutTheRest() throws Exception {
        List<String> ofTheGatewayPayment = List.of("user-1", "RAZORPAY", "order_sample1", "txn_sample1", "track-1",
                "carrier-1", "SHIPPED", "group-1", "centre-1", "sub_org_id");
        List<String> ofThePaymentRecordedByStaff = List.of("user-2", "OFFLINE", "REF778899", "UPI");

        // The same payments carry these values when the value is full.
        String fullGateway = answer(GATEWAY, "full");
        for (String value : ofTheGatewayPayment) {
            assertTrue(fullGateway.contains(value), value);
        }
        String fullRecorded = answer(RECORDED_BY_STAFF, "full");
        for (String value : ofThePaymentRecordedByStaff) {
            assertTrue(fullRecorded.contains(value), value);
        }

        String minimalGateway = answer(GATEWAY, "minimal");
        for (String value : ofTheGatewayPayment) {
            assertFalse(minimalGateway.contains(value), value);
        }
        String minimalRecorded = answer(RECORDED_BY_STAFF, "minimal");
        for (String value : ofThePaymentRecordedByStaff) {
            assertFalse(minimalRecorded.contains(value), value);
        }

        // What the gateway stored and how a payment recorded by hand was paid go out with neither value.
        for (String never : List.of("example.com", "WALLET_A", "paid at the desk", "staff-1")) {
            for (String answered : List.of(fullGateway, fullRecorded, minimalGateway, minimalRecorded)) {
                assertFalse(answered.contains(never), never);
            }
        }
    }

    @Test
    @DisplayName("a payment in which nothing but the id was filled is answered the same with either value")
    void nothingFilledLooksTheSame() throws Exception {
        assertEquals(answer(NOTHING_FILLED, "full"), answer(NOTHING_FILLED, "minimal"));
        assertEquals(NOTHING_FILLED, json(answer(NOTHING_FILLED, "minimal")).get("id").asText());
    }

    @Test
    @DisplayName("any value other than minimal is read as full")
    void otherValuesAreReadAsFull() throws Exception {
        for (String value : Arrays.asList(null, "", " ", "full", "FULL", "min", "reduced", "true", "enforce")) {
            assertEquals(withEveryField(GATEWAY), answer(GATEWAY, value), "value: " + value);
        }
        for (String value : List.of("minimal", "MINIMAL", " minimal ")) {
            assertEquals(onlyWhatThePagesRead(json(withEveryField(GATEWAY))), json(answer(GATEWAY, value)),
                    "value: " + value);
        }
    }

    @Test
    @DisplayName("the request of the payment pages, sent without sign-in, gets what they read with either value")
    void requestOfThePaymentPages() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();
        for (String value : List.of("full", "minimal")) {
            value(value);
            JsonNode answer = json(mvc.perform(get("/admin-core-service/open/v1/payment-log")
                            .param("paymentLogId", JUST_STARTED))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString());

            assertEquals(JUST_STARTED, answer.get("id").asText(), value);
            assertEquals("PAYMENT_PENDING", answer.get("payment_status").asText(), value);
            assertEquals("INITIATED", answer.get("status").asText(), value);
            assertEquals(250.0, answer.get("payment_amount").asDouble(), value);
            assertEquals("USD", answer.get("currency").asText(), value);
            assertEquals(!"minimal".equals(value), answer.get("user_id").isTextual(), value);
            assertEquals(!"minimal".equals(value), answer.get("vendor").isTextual(), value);
            assertEquals(!"minimal".equals(value), answer.get("transaction_id").isTextual(), value);
        }
    }

    @Test
    @DisplayName("a payment that does not exist is refused the same way with either value")
    void paymentThatDoesNotExist() {
        when(repository.findById("pay-9")).thenReturn(Optional.empty());
        for (String value : List.of("full", "minimal")) {
            value(value);
            RuntimeException refused = assertThrows(RuntimeException.class, () -> controller.getPaymentLog("pay-9"));
            assertEquals(RuntimeException.class, refused.getClass(), value);
            assertEquals("Payment log not found with ID: pay-9", refused.getMessage(), value);
        }
    }

    @Test
    @DisplayName("an empty answer of the service stays empty with either value")
    void emptyAnswerStaysEmpty() {
        OpenPaymentLogController route = OpenExtraFieldsReaders.built(OpenPaymentLogController.class, extraFields,
                mock(PaymentLogService.class));
        for (String value : List.of("full", "minimal")) {
            value(value);
            ResponseEntity<PaymentLogDTO> answer = route.getPaymentLog(GATEWAY);
            assertEquals(200, answer.getStatusCode().value(), value);
            assertNull(answer.getBody(), value);
        }
    }

    @Test
    @DisplayName("the payment is read once from the store with either value, and nothing else is read")
    void oneReadOfTheStore() throws Exception {
        answer(GATEWAY, "full");
        answer(GATEWAY, "minimal");

        verify(repository, times(2)).findById(GATEWAY);
        verifyNoMoreInteractions(repository);
    }

    @Test
    @DisplayName("the service other routes share maps a payment with every field, whatever the value")
    void serviceIsTheSameCode() throws Exception {
        value("minimal");

        assertEquals(JSON.writeValueAsString(gatewayPayment().mapToDTO()),
                JSON.writeValueAsString(service.getPaymentLog(GATEWAY)));
        PaymentLogDTO recorded = service.getPaymentLog(RECORDED_BY_STAFF);
        assertEquals("user-2", recorded.getUserId());
        assertEquals("REF778899", recorded.getPaymentReference());
        assertEquals("staff-1", recorded.getRecordedByUserId());
    }
}
