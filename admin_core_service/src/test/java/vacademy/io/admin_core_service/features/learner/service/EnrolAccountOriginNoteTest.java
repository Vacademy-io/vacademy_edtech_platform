package vacademy.io.admin_core_service.features.learner.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.commerce.common.CommercePlans;
import vacademy.io.admin_core_service.features.course_settings.service.LeadConversionPolicyService;
import vacademy.io.admin_core_service.features.audience.service.UserLeadProfileService;
import vacademy.io.admin_core_service.features.enroll_invite.entity.EnrollInvite;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.enroll_invite.service.EnrollInviteService;
import vacademy.io.admin_core_service.features.institute.service.InstitutePaymentGatewayMappingService;
import vacademy.io.admin_core_service.features.invoice.service.CheckoutTaxService;
import vacademy.io.admin_core_service.features.learner.controller.LearnerEnrollRequestController;
import vacademy.io.admin_core_service.features.learner.dto.v2.LearnerPackageSessionEnrollmentItemDTO;
import vacademy.io.admin_core_service.features.learner.dto.v2.MultiPackageLearnerEnrollRequestDTO;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.payments.manager.PaymentServiceFactory;
import vacademy.io.admin_core_service.features.payments.manager.PaymentServiceStrategy;
import vacademy.io.admin_core_service.features.product_page.service.ProductPageAutoLoginService;
import vacademy.io.admin_core_service.features.regional_pricing.service.RegionalPriceResolver;
import vacademy.io.admin_core_service.features.stock_hold.service.StockHoldService;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentPlan;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentOptionService;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentPlanService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollResponseDTO;
import vacademy.io.common.auth.dto.learner.LearnerPackageSessionsEnrollDTO;
import vacademy.io.common.payment.dto.PaymentInitiationRequestDTO;
import vacademy.io.common.payment.dto.PaymentResponseDTO;
import vacademy.io.common.payment.enums.PaymentGateway;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Where the enrol services note that a call created its account ({@link EnrollAccountOrigin}):
 * from auth-service's answer to the learner create-or-get and from nothing a request carries;
 * never for an account that was found, for one the request named by its id, or for a payment
 * confirmation. Also: the calls that take no note take the same account step, and a confirmed
 * payment answers through {@code POST /v1/learner/enroll} with each value of
 * {@code enrol.answer.existing-account}
 * (the real enrol service; auth-service, the gateway and the repositories are mocked).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EnrolAccountOriginNoteTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String INSTITUTE = "inst-1";
    private static final String STORED_EMAIL = "asha.rao@example.com";

    // ── the single enrol service ────────────────────────────────────────────

    private static <T> T withMocks(T service) throws Exception {
        for (Class<?> c = service.getClass(); c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (f.isAnnotationPresent(Autowired.class) && !f.getType().isPrimitive()
                        && !Modifier.isFinal(f.getType().getModifiers())) {
                    f.setAccessible(true);
                    f.set(service, mock(f.getType()));
                }
            }
        }
        return service;
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Object service, String name) throws Exception {
        Field f = service.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return (T) f.get(service);
    }

    private static EnrollInvite invite(String settingJson) {
        EnrollInvite invite = new EnrollInvite();
        invite.setId("invite-1");
        invite.setInstituteId(INSTITUTE);
        invite.setSettingJson(settingJson);
        return invite;
    }

    /** What a person typed into the enrol form. */
    private static UserDTO typed(String id, String email, String password) {
        UserDTO user = new UserDTO();
        user.setId(id);
        user.setEmail(email);
        user.setFullName("Typed Name");
        user.setMobileNumber("919999999999");
        user.setPassword(password);
        user.setRoles(new ArrayList<>(List.of("STUDENT")));
        return user;
    }

    /** The account as auth-service answers for it; the password only when it created the account. */
    private static UserDTO account(String id, String password) {
        UserDTO user = new UserDTO();
        user.setId(id);
        user.setUsername("asha.rao");
        user.setEmail(STORED_EMAIL);
        user.setFullName("Asha Rao");
        user.setMobileNumber("919999999999");
        user.setAddressLine("12 Lake Road");
        user.setDateOfBirth(new Date(631152000000L));
        user.setRootUser(true);
        user.setPassword(password);
        user.setRoles(new ArrayList<>(List.of("STUDENT", "ADMIN")));
        return user;
    }

    private static LearnerEnrollRequestDTO request(UserDTO user) {
        LearnerPackageSessionsEnrollDTO enroll = new LearnerPackageSessionsEnrollDTO();
        enroll.setEnrollInviteId("invite-1");
        LearnerEnrollRequestDTO request = new LearnerEnrollRequestDTO();
        request.setInstituteId(INSTITUTE);
        request.setUser(user);
        request.setLearnerPackageSessionEnroll(enroll);
        return request;
    }

    /** An enrol service whose learner create-or-get answers {@code answered}; the next step stops the call. */
    private static LearnerEnrollRequestService enrolServiceUpToTheAccount(UserDTO answered) throws Exception {
        LearnerEnrollRequestService service = withMocks(new LearnerEnrollRequestService());
        when(EnrolAccountOriginNoteTest.<EnrollInviteService>field(service, "enrollInviteService").findById("invite-1"))
                .thenReturn(invite(null));
        when(EnrolAccountOriginNoteTest.<AuthService>field(service, "authService")
                .createUserFromAuthServiceForLearnerEnrollment(any(UserDTO.class), any(), anyBoolean(), any()))
                .thenReturn(answered);
        doThrow(new IllegalStateException("stop here"))
                .when(EnrolAccountOriginNoteTest.<LearnerCouponService>field(service, "learnerCouponService"))
                .generateCouponCodeForLearner(any(), any(), any());
        return service;
    }

    @Test
    @DisplayName("an account the learner create-or-get created is noted: auth-service answered with its first password")
    void aCreatedAccountIsNoted() throws Exception {
        LearnerEnrollRequestService service = enrolServiceUpToTheAccount(account("user-new", "first-pass-1"));
        EnrollAccountOrigin origin = new EnrollAccountOrigin();
        LearnerEnrollRequestDTO request = request(typed(null, "new@example.com", "typed-pass"));

        IllegalStateException stop = assertThrows(IllegalStateException.class,
                () -> service.recordLearnerRequest(request, Map.of(), origin));

        assertEquals("stop here", stop.getMessage());
        assertTrue(origin.createdInThisCall("user-new"));
        assertFalse(origin.createdInThisCall("user-1"));
        // The user carried on is the account, with the password the answer brought.
        assertEquals("user-new", request.getUser().getId());
        assertEquals("first-pass-1", request.getUser().getPassword());
    }

    @Test
    @DisplayName("an account that was found is not noted: auth-service answered without a password, whatever was typed")
    void anAccountThatWasFoundIsNotNoted() throws Exception {
        for (String noPassword : Arrays.asList(null, "", "  ")) {
            LearnerEnrollRequestService service = enrolServiceUpToTheAccount(account("user-1", noPassword));
            EnrollAccountOrigin origin = new EnrollAccountOrigin();
            LearnerEnrollRequestDTO request = request(typed(null, STORED_EMAIL, "typed-pass"));

            assertThrows(IllegalStateException.class, () -> service.recordLearnerRequest(request, Map.of(), origin));

            assertFalse(origin.createdInThisCall("user-1"), "password: " + noPassword);
            assertEquals("user-1", request.getUser().getId());
        }
    }

    @Test
    @DisplayName("a request that names an account by its id is not noted, whatever password it carries")
    void anAccountNamedByItsIdIsNotNoted() throws Exception {
        LearnerEnrollRequestService service = enrolServiceUpToTheAccount(account("user-new", "first-pass-1"));
        EnrollAccountOrigin origin = new EnrollAccountOrigin();
        LearnerEnrollRequestDTO request = request(typed("user-1", STORED_EMAIL, "typed-pass"));

        // No payment option in the request: the call stops right after the account step.
        IllegalArgumentException stop = assertThrows(IllegalArgumentException.class,
                () -> service.recordLearnerRequest(request, Map.of(), origin));

        assertEquals("Payment Option ID is required.", stop.getMessage());
        assertFalse(origin.createdInThisCall("user-1"));
        assertFalse(origin.createdInThisCall("user-new"));
        verify(EnrolAccountOriginNoteTest.<AuthService>field(service, "authService"), never())
                .createUserFromAuthServiceForLearnerEnrollment(any(), any(), anyBoolean(), any());
    }

    @Test
    @DisplayName("the calls that take no note take the same account step: the request then carries the account auth-service answered")
    void theCallsWithoutANoteTakeTheSameAccountStep() throws Exception {
        for (int call = 0; call < 3; call++) {
            LearnerEnrollRequestService service = enrolServiceUpToTheAccount(account("user-new", "first-pass-1"));
            LearnerEnrollRequestDTO request = request(typed(null, "new@example.com", "typed-pass"));
            int which = call;

            IllegalStateException stop = assertThrows(IllegalStateException.class, () -> {
                if (which == 0) {
                    service.recordLearnerRequest(request);
                } else if (which == 1) {
                    service.recordLearnerRequest(request, Map.of());
                } else {
                    service.recordLearnerRequest(request, Map.of(), null);
                }
            });

            assertEquals("stop here", stop.getMessage());
            assertEquals("user-new", request.getUser().getId());
            assertEquals("first-pass-1", request.getUser().getPassword());
            assertEquals(List.of("STUDENT"), request.getUser().getRoles());
        }
    }

    // ── a confirmed payment ─────────────────────────────────────────────────

    private static final String LOGIN_AFTER_PAYMENT = "{\"postformfillConfiguration\":{\"autoLoginAfterPayment\":true}}";

    /** An enrol service set up to confirm a gateway payment of the stored account "user-1". */
    private static LearnerEnrollRequestService enrolServiceForAConfirmedPayment() throws Exception {
        LearnerEnrollRequestService service = withMocks(new LearnerEnrollRequestService());
        when(EnrolAccountOriginNoteTest.<EnrollInviteService>field(service, "enrollInviteService").findById("invite-1"))
                .thenReturn(invite(LOGIN_AFTER_PAYMENT));
        when(EnrolAccountOriginNoteTest.<EnrollInviteRepository>field(service, "enrollInviteRepository")
                .findById("invite-1")).thenReturn(Optional.of(invite(LOGIN_AFTER_PAYMENT)));
        PaymentServiceStrategy gateway = mock(PaymentServiceStrategy.class);
        when(gateway.isClientPaymentConfirmation(any())).thenReturn(true);
        when(gateway.verifyClientPaymentConfirmation(any(), any())).thenReturn("order_rzp1");
        when(EnrolAccountOriginNoteTest.<PaymentServiceFactory>field(service, "paymentServiceFactory")
                .getStrategy(PaymentGateway.RAZORPAY)).thenReturn(gateway);
        when(EnrolAccountOriginNoteTest.<InstitutePaymentGatewayMappingService>field(service,
                "institutePaymentGatewayMappingService").findInstitutePaymentGatewaySpecifData(anyString(), anyString()))
                .thenReturn(Map.of());
        UserPlan plan = new UserPlan();
        plan.setId("plan-1");
        PaymentLog log = new PaymentLog();
        log.setId("log-1");
        log.setUserId("user-1");
        log.setPaymentAmount(499.0);
        log.setUserPlan(plan);
        log.setCreatedAt(java.time.LocalDateTime.now());
        when(EnrolAccountOriginNoteTest.<PaymentLogRepository>field(service, "paymentLogRepository")
                .findAllByOrderIdInJson("order_rzp1")).thenReturn(List.of(log));
        AuthService authService = field(service, "authService");
        when(authService.getUsersFromAuthServiceByUserIds(List.of("user-1")))
                .thenAnswer(call -> List.of(account("user-1", null)));
        when(EnrolAccountOriginNoteTest.<ProductPageAutoLoginService>field(service, "autoLoginService")
                .issueForInvite(any(), eq("log-1"), any(), eq(INSTITUTE))).thenReturn("code-1");
        return service;
    }

    private static LearnerEnrollRequestDTO confirmation(UserDTO user) {
        LearnerEnrollRequestDTO request = request(user);
        PaymentInitiationRequestDTO payment = new PaymentInitiationRequestDTO();
        payment.setVendor("RAZORPAY");
        request.getLearnerPackageSessionEnroll().setPaymentInitiationRequest(payment);
        return request;
    }

    /** The answer to a confirmed payment as the enrol code builds it. */
    private static LearnerEnrollResponseDTO confirmedAnswer(UserDTO user) {
        Map<String, Object> paid = new LinkedHashMap<>();
        paid.put("paymentStatus", "PAID");
        paid.put("gatewayOrderId", "order_rzp1");
        paid.put("amount", 499.0);
        PaymentResponseDTO payment = new PaymentResponseDTO();
        payment.setOrderId("log-1");
        payment.setResponseData(paid);
        LearnerEnrollResponseDTO answer = new LearnerEnrollResponseDTO();
        answer.setUser(user);
        answer.setPaymentResponse(payment);
        answer.setUserPlanId("plan-1");
        answer.setLoginCode("code-1");
        return answer;
    }

    private static LearnerEnrollRequestController route5(LearnerEnrollRequestService service, String value) {
        PublicEnrollAnswer rule = new PublicEnrollAnswer();
        rule.enrolAnswerExistingAccount = value;
        LearnerEnrollRequestController controller = new LearnerEnrollRequestController();
        ReflectionTestUtils.setField(controller, "learnerEnrollRequestService", service);
        ReflectionTestUtils.setField(controller, "openLearnerEnrollService", mock(OpenLearnerEnrollService.class));
        ReflectionTestUtils.setField(controller, "additionalChargeValidator", mock(AdditionalChargeValidator.class));
        ReflectionTestUtils.setField(controller, "publicEnrollRoleGuard", mock(PublicEnrollRoleGuard.class));
        ReflectionTestUtils.setField(controller, "publicEnrollAnswer", rule);
        return controller;
    }

    private static JsonNode confirmedThroughRoute5(String value, UserDTO typed) throws Exception {
        LearnerEnrollRequestService service = enrolServiceForAConfirmedPayment();
        JsonNode answer = JSON.valueToTree(route5(service, value).enrollLearner(confirmation(typed)).getBody());
        verify(EnrolAccountOriginNoteTest.<PaymentLogService>field(service, "paymentLogService"))
                .updatePaymentLog("log-1", "PAID", INSTITUTE);
        verify(EnrolAccountOriginNoteTest.<AuthService>field(service, "authService"), never())
                .createUserFromAuthServiceForLearnerEnrollment(any(), any(), anyBoolean(), any());
        return answer;
    }

    private static JsonNode neverFilledUser(String id, String email) {
        ObjectNode user = JSON.valueToTree(new UserDTO());
        user.put("id", id);
        if (email != null) {
            user.put("email", email);
        }
        user.putArray("roles");
        return user;
    }

    @Test
    @DisplayName("a confirmed payment is not noted, and the payment is confirmed")
    void aConfirmedPaymentIsNotNoted() throws Exception {
        for (UserDTO typed : Arrays.asList(typed(null, STORED_EMAIL, "typed-pass"),
                typed("user-1", STORED_EMAIL, "typed-pass"), null)) {
            LearnerEnrollRequestService service = enrolServiceForAConfirmedPayment();
            EnrollAccountOrigin origin = new EnrollAccountOrigin();

            LearnerEnrollResponseDTO answer = service.recordLearnerRequest(confirmation(typed), Map.of(), origin);

            assertEquals("user-1", answer.getUser().getId());
            assertFalse(origin.createdInThisCall("user-1"));
            verify(EnrolAccountOriginNoteTest.<PaymentLogService>field(service, "paymentLogService"))
                    .updatePaymentLog("log-1", "PAID", INSTITUTE);
        }
    }

    @Test
    @DisplayName("route 5, a confirmed payment: full answers with the stored account, minimal with its id")
    void aConfirmedPaymentThroughRoute5() throws Exception {
        JsonNode asBuilt = JSON.valueToTree(confirmedAnswer(account("user-1", null)));

        // The page sends the typed details again, without an id: the account is read by the payment's user.
        assertEquals(asBuilt, confirmedThroughRoute5("full", typed(null, "Asha.Rao@example.com", "typed-pass")));
        assertEquals(asBuilt, confirmedThroughRoute5("anything else", typed(null, "Asha.Rao@example.com", "typed-pass")));
        assertEquals("asha.rao", asBuilt.get("user").get("username").asText());
        assertEquals("12 Lake Road", asBuilt.get("user").get("address_line").asText());

        JsonNode minimal = confirmedThroughRoute5("minimal", typed(null, "Asha.Rao@example.com", "typed-pass"));
        ObjectNode expected = asBuilt.deepCopy();
        expected.set("user", neverFilledUser("user-1", "Asha.Rao@example.com"));
        assertEquals(expected, minimal);
        assertEquals("code-1", minimal.get("login_code").asText());
        assertEquals("PAID", minimal.get("payment_response").get("response_data").get("paymentStatus").asText());

        // Another address typed, or none: the stored one is not answered.
        assertEquals(neverFilledUser("user-1", null),
                confirmedThroughRoute5("minimal", typed(null, "someone.else@example.com", "typed-pass")).get("user"));
        assertEquals(STORED_EMAIL,
                confirmedThroughRoute5("full", typed(null, "someone.else@example.com", "typed-pass"))
                        .get("user").get("email").asText());
        assertEquals(neverFilledUser("user-1", null), confirmedThroughRoute5("minimal", null).get("user"));
        assertEquals(asBuilt, confirmedThroughRoute5("full", null));
    }

    @Test
    @DisplayName("route 5, a confirmed payment of a request that carried a user id: full echoes that user, minimal answers its id")
    void aConfirmedPaymentOfARequestWithAUserId() throws Exception {
        UserDTO echoed = typed("typed-id", "typed@example.com", "typed-pass");
        JsonNode asBuilt = JSON.valueToTree(confirmedAnswer(echoed));

        assertEquals(asBuilt, confirmedThroughRoute5("full", typed("typed-id", "typed@example.com", "typed-pass")));
        assertEquals("typed@example.com", asBuilt.get("user").get("email").asText());
        assertEquals("typed-pass", asBuilt.get("user").get("password").asText());

        JsonNode minimal = confirmedThroughRoute5("minimal", typed("typed-id", "typed@example.com", "typed-pass"));
        ObjectNode expected = asBuilt.deepCopy();
        expected.set("user", neverFilledUser("typed-id", null));
        assertEquals(expected, minimal);
    }

    // ── the order of several lines (route 6) ────────────────────────────────

    @Mock private LearnerEnrollRequestService learnerEnrollRequestService;
    @Mock private PaymentLogService paymentLogService;
    @Mock private PaymentPlanService paymentPlanService;
    @Mock private PaymentOptionService paymentOptionService;
    @Mock private AuthService authService;
    @Mock private UserLeadProfileService userLeadProfileService;
    @Mock private LeadConversionPolicyService leadConversionPolicyService;
    @Mock private PackageSessionRepository packageSessionRepository;
    @Mock private EnrollInviteRepository enrollInviteRepository;
    @Mock private RegionalPriceResolver regionalPriceResolver;
    @Mock private StockHoldService stockHoldService;
    @Mock private AdditionalChargeValidator additionalChargeValidator;
    @Mock private PaymentLogRepository paymentLogRepository;
    @Mock private CheckoutTaxService checkoutTaxService;
    @Mock private CommercePlans commercePlans;

    @InjectMocks private MultiPackageLearnerEnrollService orderService;

    private final List<LearnerEnrollResponseDTO> answeredPerLine = new ArrayList<>();

    @BeforeEach
    void anOrderOfTwoLines() {
        when(paymentPlanService.findById("plan-book")).thenReturn(Optional.of(plan("plan-book", 100)));
        when(paymentPlanService.findById("plan-ship")).thenReturn(Optional.of(plan("plan-ship", 50)));
        when(additionalChargeValidator.packageTypes(any())).thenReturn(
                Map.of("ps-book", "COURSE", "ps-ship", "DELIVERY_CHARGE"));
        when(checkoutTaxService.addTaxToLines(anyString(), anyList(), anyList()))
                .thenAnswer(call -> call.getArgument(2));
        PaymentLog mainLog = new PaymentLog();
        mainLog.setId("log-book");
        mainLog.setPaymentAmount(150.0);
        mainLog.setPaymentSpecificData("{\"childPaymentLogIds\":[]}");
        PaymentLog shippingLog = new PaymentLog();
        shippingLog.setId("log-ship");
        shippingLog.setPaymentAmount(50.0);
        when(paymentLogRepository.findById("log-book")).thenReturn(Optional.of(mainLog));
        when(paymentLogRepository.findById("log-ship")).thenReturn(Optional.of(shippingLog));

        when(learnerEnrollRequestService.recordLearnerRequest(any(LearnerEnrollRequestDTO.class), anyMapOfObject()))
                .thenAnswer(call -> lineAnswer(call.getArgument(0)));
        when(learnerEnrollRequestService.recordLearnerRequest(any(LearnerEnrollRequestDTO.class), anyMapOfObject(),
                any(EnrollAccountOrigin.class)))
                .thenAnswer(call -> {
                    call.getArgument(2, EnrollAccountOrigin.class).accountCreated("user-new");
                    return lineAnswer(call.getArgument(0));
                });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> anyMapOfObject() {
        return any(Map.class);
    }

    private LearnerEnrollResponseDTO lineAnswer(LearnerEnrollRequestDTO line) {
        String psId = line.getLearnerPackageSessionEnroll().getPackageSessionIds().get(0);
        PaymentResponseDTO payment = new PaymentResponseDTO();
        payment.setOrderId("ps-book".equals(psId) ? "log-book" : "log-ship");
        LearnerEnrollResponseDTO response = new LearnerEnrollResponseDTO();
        response.setPaymentResponse(payment);
        response.setUser(account("user-new", "first-pass-1"));
        answeredPerLine.add(response);
        return response;
    }

    private static PaymentPlan plan(String id, double price) {
        PaymentPlan plan = new PaymentPlan();
        plan.setId(id);
        plan.setActualPrice(price);
        plan.setStatus("ACTIVE");
        return plan;
    }

    private static LearnerPackageSessionEnrollmentItemDTO line(String psId, String planId) {
        LearnerPackageSessionEnrollmentItemDTO item = new LearnerPackageSessionEnrollmentItemDTO();
        item.setPackageSessionId(psId);
        item.setPlanId(planId);
        item.setEnrollInviteId("invite-" + psId);
        item.setRequestedQuantity(1);
        return item;
    }

    private static MultiPackageLearnerEnrollRequestDTO cart() {
        MultiPackageLearnerEnrollRequestDTO request = new MultiPackageLearnerEnrollRequestDTO();
        request.setInstituteId(INSTITUTE);
        request.setUser(typed(null, "new@example.com", "typed-pass"));
        request.setLearnerPackageSessionEnrollments(
                new ArrayList<>(List.of(line("ps-book", "plan-book"), line("ps-ship", "plan-ship"))));
        PaymentInitiationRequestDTO pay = new PaymentInitiationRequestDTO();
        pay.setVendor("RAZORPAY");
        pay.setAmount(150.0);
        request.setPaymentInitiationRequest(pay);
        return request;
    }

    @Test
    @DisplayName("an order hands its note to the first line, whose account the answer carries, and to no other line")
    void anOrderHandsTheNoteToItsFirstLineOnly() {
        EnrollAccountOrigin origin = new EnrollAccountOrigin();

        LearnerEnrollResponseDTO answer = orderService.enrollMultiPackage(cart(), origin);

        assertEquals(2, answeredPerLine.size());
        assertSame(answeredPerLine.get(0), answer);
        assertTrue(origin.createdInThisCall(answer.getUser().getId()));
        verify(learnerEnrollRequestService, times(1)).recordLearnerRequest(any(), anyMapOfObject(), same(origin));
        verify(learnerEnrollRequestService, times(1)).recordLearnerRequest(any(), anyMapOfObject());
    }

    @Test
    @DisplayName("an order without a note, as the admin route places it, calls each line without one and returns the first line's answer")
    void anOrderWithoutANoteHandsOnNone() {
        for (int call = 0; call < 2; call++) {
            answeredPerLine.clear();

            LearnerEnrollResponseDTO answer = call == 0
                    ? orderService.enrollMultiPackage(cart())
                    : orderService.enrollMultiPackage(cart(), null);

            assertEquals(2, answeredPerLine.size());
            assertSame(answeredPerLine.get(0), answer);
            // The answer is the first line's own, user and all.
            LearnerEnrollResponseDTO ofTheFirstLine = new LearnerEnrollResponseDTO();
            PaymentResponseDTO payment = new PaymentResponseDTO();
            payment.setOrderId("log-book");
            ofTheFirstLine.setPaymentResponse(payment);
            ofTheFirstLine.setUser(account("user-new", "first-pass-1"));
            assertEquals(JSON.<JsonNode>valueToTree(ofTheFirstLine), JSON.<JsonNode>valueToTree(answer));
            assertNull(answer.getLoginCode());
        }
        verify(learnerEnrollRequestService, times(4)).recordLearnerRequest(any(), anyMapOfObject());
        verify(learnerEnrollRequestService, never()).recordLearnerRequest(any(), anyMapOfObject(), any());
    }
}
