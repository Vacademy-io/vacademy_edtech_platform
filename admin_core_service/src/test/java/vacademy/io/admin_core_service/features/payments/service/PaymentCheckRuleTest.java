package vacademy.io.admin_core_service.features.payments.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.fee_management.dto.OpenCpoPayInstallmentsRequestDTO;
import vacademy.io.admin_core_service.features.fee_management.dto.PayInstallmentsRequestDTO;
import vacademy.io.admin_core_service.features.fee_management.entity.StudentFeePayment;
import vacademy.io.admin_core_service.features.fee_management.repository.StudentFeePaymentRepository;
import vacademy.io.admin_core_service.features.fee_management.service.CpoDuesCalculator;
import vacademy.io.admin_core_service.features.fee_management.service.LearnerInstallmentPaymentService;
import vacademy.io.admin_core_service.features.fee_management.service.OpenCpoFeeService;
import vacademy.io.admin_core_service.features.payments.enums.WebHookStatus;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentOption;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentPlan;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.UserPlanRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.payment.dto.PaymentInitiationRequestDTO;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** {@link PaymentCheckRule} and the places that ask it. */
class PaymentCheckRuleTest {

    private static final String OWN = "inst-1";
    private static final String OTHER = "inst-2";

    private final PaymentLogRepository logs = mock(PaymentLogRepository.class);

    private static UserPlan plan(String id, String institute) {
        EnrollInvite invite = new EnrollInvite();
        invite.setInstituteId(institute);
        UserPlan plan = new UserPlan();
        plan.setId(id);
        plan.setEnrollInvite(invite);
        return plan;
    }

    private static PaymentLog log(String id, UserPlan plan, String data) {
        PaymentLog log = new PaymentLog();
        log.setId(id);
        log.setUserPlan(plan);
        log.setPaymentSpecificData(data);
        return log;
    }

    private PaymentLogService logService(String mode) {
        PaymentLogService service = new PaymentLogService();
        ReflectionTestUtils.setField(service, "paymentLogRepository", logs);
        ReflectionTestUtils.setField(service, "paymentCheckRule", new PaymentCheckRule(mode));
        return service;
    }

    // -- the rule --

    @Test
    void anUnknownOwnerRefusesNobody() {
        PaymentCheckRule rule = new PaymentCheckRule("enforce");
        assertDoesNotThrow(() -> rule.requireSameInstitute("x", OWN, Arrays.asList(null, "", OWN)));
        assertDoesNotThrow(() -> rule.requireSameInstitute("x", null, List.of(OTHER)));
        assertThrows(ForbiddenException.class, () -> rule.requireSameInstitute("x", OWN, List.of(OWN, OTHER)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "log", "off", "anything"})
    void onlyEnforceRefuses(String mode) {
        PaymentCheckRule rule = new PaymentCheckRule(mode);
        assertDoesNotThrow(() -> rule.check("x", () -> rule.requireSameInstitute("x", OWN, List.of(OTHER))));
    }

    @Test
    void aLookupThatFailsRefusesNobody() {
        PaymentCheckRule rule = new PaymentCheckRule("enforce");
        assertDoesNotThrow(() -> rule.check("x", () -> {
            throw new IllegalStateException();
        }));
    }

    @Test
    void lessOrAnotherCurrencyIsRefusedMoreIsNot() {
        PaymentCheckRule rule = new PaymentCheckRule("enforce");
        assertThrows(ForbiddenException.class, () -> rule.requireWhatIsOwed("x", OWN, 1.0, "INR", 500.0, "INR"));
        assertThrows(ForbiddenException.class, () -> rule.requireWhatIsOwed("x", OWN, null, "INR", 500.0, "INR"));
        assertThrows(ForbiddenException.class,
                () -> rule.requireWhatIsOwed("x", OWN, Double.NaN, "INR", 500.0, "INR"));
        assertThrows(ForbiddenException.class, () -> rule.requireWhatIsOwed("x", OWN, 500.0, "JPY", 500.0, "INR"));
        assertDoesNotThrow(() -> rule.requireWhatIsOwed("x", OWN, 500.0, "inr", 500.0, "INR"));
        assertDoesNotThrow(() -> rule.requireWhatIsOwed("x", OWN, 600.0, null, 500.0, "INR"));
        assertDoesNotThrow(() -> rule.requireWhatIsOwed("x", OWN, 1.0, "INR", null, null));
    }

    // -- a status that is applied --

    @Test
    void anotherInstituteCannotConfirmAPayment() {
        when(logs.findAllByOrderIdInOriginalRequest("log-1")).thenReturn(List.of(log("log-1", plan("p", OWN), null)));

        assertThrows(ForbiddenException.class,
                () -> logService("enforce").updatePaymentLog("log-1", "PAID", OTHER));

        verify(logs, never()).markPaidIfNotAlready(anyString(), any(), any());
    }

    @Test
    void aCartIsConfirmedByTheInstituteOfItsCourses() {
        PaymentLog cart = log("cart", null,
                "{\"originalRequest\":{\"institute_id\":\"inst-2\"},\"childPaymentLogIds\":[\"line\"]}");
        when(logs.findAllByOrderIdInOriginalRequest("cart")).thenReturn(List.of(cart));
        when(logs.findById("line")).thenReturn(Optional.of(log("line", plan("p", OWN), null)));

        assertThrows(ForbiddenException.class, () -> logService("enforce").updatePaymentLog("cart", "PAID", OTHER));
    }

    @Test
    void theOwnersOfAnOrderAreReadByIdThenByTheOrderReference() {
        when(logs.findById("log-1")).thenReturn(Optional.of(log("log-1", plan("p", OWN), null)));
        when(logs.findAllByOrderIdInJson("order_9")).thenReturn(List.of(log("log-9", plan("p", OTHER), null)));
        PaymentLogService service = logService("log");
        assertEquals(List.of(OWN), service.owningInstitutesOfOrder("log-1"));
        assertEquals(List.of(OTHER), service.owningInstitutesOfOrder("order_9"));
        assertEquals(List.of(), service.owningInstitutesOfOrder("nothing"));
    }

    // -- a webhook --

    private void webhook(String mode, String type, String signer, WebHookStatus status, boolean applied) {
        PaymentLogService logService = mock(PaymentLogService.class);
        when(logService.owningInstitutesOfOrder("log-1")).thenReturn(List.of(OWN));
        WebHookService webHooks = mock(WebHookService.class);
        RazorpayWebHookService service = new RazorpayWebHookService();
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "paymentLogService", logService);
        ReflectionTestUtils.setField(service, "paymentLogRepository", logs);
        ReflectionTestUtils.setField(service, "webHookService", webHooks);
        ReflectionTestUtils.setField(service, "paymentCheckRule", new PaymentCheckRule(mode));
        String payload = "{\"event\":\"payment.failed\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_1\","
                + "\"notes\":{\"orderId\":\"log-1\",\"instituteId\":\"" + signer + "\",\"payment_type\":\"" + type
                + "\"}}}}}";

        ResponseEntity<String> answer = ReflectionTestUtils.invokeMethod(service, "processVerifiedPayload", "wh",
                payload, signer);

        assertEquals(200, answer.getStatusCode().value());
        verify(webHooks).updateWebHookStatus(eq("wh"), eq(status), any());
        verify(logService, applied ? org.mockito.Mockito.times(1) : never())
                .updatePaymentLog("log-1", "FAILED", signer);
    }

    @Test
    void aWebhookSignedByAnotherInstituteIsAcknowledgedAndChangesNothing() {
        webhook("enforce", "INITIAL", OTHER, WebHookStatus.FAILED, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SCHOOL", "RENEWAL", "PLAN_CHANGE", "APPLICATION_FEE"})
    void soIsOneOfAnyOtherPaymentType(String type) {
        webhook("enforce", type, OTHER, WebHookStatus.FAILED, false);
    }

    @Test
    void theOwnersWebhookIsAppliedAndInLogModeEveryWebhookIs() {
        webhook("enforce", "INITIAL", OWN, WebHookStatus.PROCESSED, true);
        webhook("log", "INITIAL", OTHER, WebHookStatus.PROCESSED, true);
    }

    // -- a payment for a plan, started from a request --

    private void startForPlan(UserPlan plan, String institute, double amount) {
        PaymentService service = new PaymentService();
        ReflectionTestUtils.setField(service, "paymentLogRepository", logs);
        ReflectionTestUtils.setField(service, "paymentCheckRule", new PaymentCheckRule("enforce"));
        PaymentInitiationRequestDTO request = new PaymentInitiationRequestDTO();
        request.setAmount(amount);
        request.setCurrency("INR");
        ReflectionTestUtils.invokeMethod(service, "requireWhatThePlanSays", request, institute, plan);
    }

    private UserPlan pricedPlan(String optionType, double price, PaymentLog... newestFirst) {
        UserPlan plan = plan("p-1", OWN);
        PaymentPlan paymentPlan = new PaymentPlan();
        paymentPlan.setActualPrice(price);
        paymentPlan.setCurrency("INR");
        plan.setPaymentPlan(paymentPlan);
        PaymentOption option = new PaymentOption();
        option.setType(optionType);
        plan.setPaymentOption(option);
        when(logs.findByUserPlanIdOrderByCreatedAtDesc("p-1")).thenReturn(List.of(newestFirst));
        return plan;
    }

    private static PaymentLog charged(double amount, String data) {
        PaymentLog log = log("l", null, data);
        log.setPaymentAmount(amount);
        log.setCurrency("INR");
        return log;
    }

    @Test
    void aPlanIsPaidAtWhatTheEnrolmentCharged() {
        UserPlan discounted = pricedPlan("ONE_TIME", 1000, charged(1, null), charged(900, null));
        assertDoesNotThrow(() -> startForPlan(discounted, OWN, 900));
        assertThrows(ForbiddenException.class, () -> startForPlan(discounted, OWN, 1));
        assertThrows(ForbiddenException.class, () -> startForPlan(discounted, OTHER, 900));
    }

    @Test
    void withoutAChargeOrAfterAMandateThePriceCounts() {
        UserPlan none = pricedPlan("ONE_TIME", 1000);
        assertThrows(ForbiddenException.class, () -> startForPlan(none, OWN, 1));
        UserPlan mandate = pricedPlan("SUBSCRIPTION", 1000,
                charged(1, "{\"response\":{\"responseData\":{\"recurring\":1,\"mandateMaxAmount\":100}}}"));
        assertThrows(ForbiddenException.class, () -> startForPlan(mandate, OWN, 1));
        assertDoesNotThrow(() -> startForPlan(mandate, OWN, 1000));
    }

    @Test
    void aDonationIsAnyAmountButToItsOwnInstitute() {
        UserPlan donation = pricedPlan("DONATION", 1000);
        assertDoesNotThrow(() -> startForPlan(donation, OWN, 5));
        assertThrows(ForbiddenException.class, () -> startForPlan(donation, OTHER, 5));
    }

    // -- instalments --

    @Test
    void anInstalmentIsPaidToTheInviteWhateverTheRequestNames() {
        StudentFeePayment due = new StudentFeePayment();
        due.setId("due");
        due.setUserId("u");
        due.setUserPlanId("p");
        due.setStatus("PENDING");
        StudentFeePaymentRepository dues = mock(StudentFeePaymentRepository.class);
        when(dues.findAllById(any())).thenReturn(List.of(due));
        UserPlan plan = plan("p", OWN);
        plan.getEnrollInvite().setCurrency("INR");
        UserPlanRepository plans = mock(UserPlanRepository.class);
        when(plans.findById("p")).thenReturn(Optional.of(plan));
        CpoDuesCalculator calculator = mock(CpoDuesCalculator.class);
        when(calculator.computeOutstandingForSfpIds(any())).thenReturn(BigDecimal.valueOf(500));

        for (Object service : List.of(new LearnerInstallmentPaymentService(), new OpenCpoFeeService())) {
            PaymentService payments = mock(PaymentService.class);
            ReflectionTestUtils.setField(service, "studentFeePaymentRepository", dues);
            ReflectionTestUtils.setField(service, "userPlanRepository", plans);
            ReflectionTestUtils.setField(service, "cpoDuesCalculator", calculator);
            ReflectionTestUtils.setField(service, "paymentService", payments);
            PaymentInitiationRequestDTO asked = new PaymentInitiationRequestDTO();
            asked.setInstituteId(OTHER);
            asked.setCurrency("JPY");
            asked.setEmail("learner@example.com");
            if (service instanceof LearnerInstallmentPaymentService signedIn) {
                PayInstallmentsRequestDTO request = new PayInstallmentsRequestDTO();
                request.setInstituteId(OTHER);
                request.setStudentFeePaymentIds(List.of("due"));
                request.setPaymentInitiationRequest(asked);
                signedIn.payInstallments("u", request);
            } else {
                OpenCpoPayInstallmentsRequestDTO request = new OpenCpoPayInstallmentsRequestDTO();
                request.setUserId("u");
                request.setUserPlanId("p");
                request.setInstituteId(OTHER);
                request.setStudentFeePaymentIds(List.of("due"));
                request.setPaymentInitiationRequest(asked);
                ((OpenCpoFeeService) service).payInstallments(request);
            }
            verify(payments).handlePayment(any(), argThat(e -> "INR".equals(
                    e.getPaymentInitiationRequest().getCurrency())), eq(OWN), any(), any());
        }
    }
}
