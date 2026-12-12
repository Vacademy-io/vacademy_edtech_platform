package vacademy.io.admin_core_service.features.learner.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.commerce.common.CommercePlans;
import vacademy.io.admin_core_service.features.invoice.service.CheckoutTaxService;
import vacademy.io.admin_core_service.features.invoice.util.CheckoutTax;
import vacademy.io.admin_core_service.features.learner.dto.v2.LearnerPackageSessionEnrollmentItemDTO;
import vacademy.io.admin_core_service.features.learner.dto.v2.MultiPackageLearnerEnrollRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentLog;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.PaymentLogRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentLogService;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentOptionService;
import vacademy.io.admin_core_service.features.user_subscription.service.PaymentPlanService;
import vacademy.io.admin_core_service.features.stock_hold.service.StockHoldService;
import vacademy.io.admin_core_service.features.regional_pricing.service.RegionalPriceResolver;
import vacademy.io.admin_core_service.features.audience.service.UserLeadProfileService;
import vacademy.io.admin_core_service.features.course_settings.service.LeadConversionPolicyService;
import vacademy.io.admin_core_service.features.packages.repository.PackageSessionRepository;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollResponseDTO;
import vacademy.io.common.payment.dto.PaymentInitiationRequestDTO;
import vacademy.io.common.payment.dto.PaymentResponseDTO;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A storefront cart for an institute that adds tax on top of the listed prices: the gateway is
 * charged the lines plus tax, shipping included, each line's payment log records its own share, and
 * the gateway log is marked so the invoice reads those amounts. With the setting off the order is
 * recorded exactly as before.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MultiPackageCheckoutTaxTest {

    private static final String INSTITUTE = "inst-1";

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

    @InjectMocks private MultiPackageLearnerEnrollService service;

    private final PaymentLog mainLog = new PaymentLog();
    private final PaymentLog shippingLog = new PaymentLog();
    private final List<Map<String, Object>> extraDataPerLine = new ArrayList<>();

    @BeforeEach
    void setUp() {
        PaymentPlan book = plan("plan-book", 100);
        PaymentPlan ship = plan("plan-ship", 50);
        when(paymentPlanService.findById("plan-book")).thenReturn(Optional.of(book));
        when(paymentPlanService.findById("plan-ship")).thenReturn(Optional.of(ship));
        when(additionalChargeValidator.packageTypes(any())).thenReturn(
                Map.of("ps-book", "COURSE", "ps-ship", "DELIVERY_CHARGE"));

        mainLog.setId("log-book");
        mainLog.setPaymentAmount(150.0);
        mainLog.setPaymentSpecificData("{\"childPaymentLogIds\":[]}");
        shippingLog.setId("log-ship");
        shippingLog.setPaymentAmount(50.0);
        when(paymentLogRepository.findById("log-book")).thenReturn(Optional.of(mainLog));
        when(paymentLogRepository.findById("log-ship")).thenReturn(Optional.of(shippingLog));

        UserDTO user = new UserDTO();
        user.setId("user-1");
        user.setEmail("learner@example.com");
        when(learnerEnrollRequestService.recordLearnerRequest(any(LearnerEnrollRequestDTO.class), anyMapOfObject()))
                .thenAnswer(call -> {
                    LearnerEnrollRequestDTO dto = call.getArgument(0);
                    extraDataPerLine.add(call.getArgument(1));
                    String psId = dto.getLearnerPackageSessionEnroll().getPackageSessionIds().get(0);
                    PaymentResponseDTO payment = new PaymentResponseDTO();
                    payment.setOrderId("ps-book".equals(psId) ? "log-book" : "log-ship");
                    LearnerEnrollResponseDTO response = new LearnerEnrollResponseDTO();
                    response.setPaymentResponse(payment);
                    response.setUser(user);
                    return response;
                });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> anyMapOfObject() {
        return any(Map.class);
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
        UserDTO user = new UserDTO();
        user.setId("user-1");
        user.setEmail("learner@example.com");
        request.setUser(user);
        request.setLearnerPackageSessionEnrollments(
                new ArrayList<>(List.of(line("ps-book", "plan-book"), line("ps-ship", "plan-ship"))));
        PaymentInitiationRequestDTO pay = new PaymentInitiationRequestDTO();
        pay.setVendor("RAZORPAY");
        pay.setAmount(150.0);   // the listed prices, as the client sends them
        request.setPaymentInitiationRequest(pay);
        return request;
    }

    /** Institutes that switched on 18% tax: every line, whatever its type, plus 18%. */
    private void taxOn() {
        when(checkoutTaxService.addTaxToLines(anyString(), anyList(), anyList())).thenAnswer(call -> {
            List<Double> nets = call.getArgument(2);
            List<Double> gross = new ArrayList<>();
            for (Double net : nets) {
                gross.add(CheckoutTax.gross(net, new BigDecimal("0.18")));
            }
            return gross;
        });
    }

    private void taxOff() {
        when(checkoutTaxService.addTaxToLines(anyString(), anyList(), anyList()))
                .thenAnswer(call -> call.getArgument(2));
    }

    @Test
    @DisplayName("tax on: the gateway is charged lines + 18% (shipping included) and each line's log holds its share")
    void taxIsAddedToEveryLineAndRecordedOnEachLog() {
        taxOn();

        service.enrollMultiPackage(cart());

        // 100 -> 118, 50 -> 59, order 177
        assertEquals(177.0, extraDataPerLine.get(0).get("OVERRIDE_TOTAL_AMOUNT"));
        assertEquals(59.0, shippingLog.getPaymentAmount());
        assertEquals(118.0, mainLog.getPaymentAmount());                    // its own line, tax included
        assertTrue(mainLog.getPaymentSpecificData().contains("\"order_total\":177.0"));
        assertTrue(CheckoutTax.isMarked(mainLog.getPaymentSpecificData()));  // the invoice reads these amounts
        assertTrue(mainLog.getPaymentSpecificData().contains("childPaymentLogIds"), "existing data is kept");
    }

    @Test
    @DisplayName("tax off (every institute today): charged and recorded exactly as before")
    void taxOffChangesNothing() {
        taxOff();

        service.enrollMultiPackage(cart());

        assertEquals(150.0, extraDataPerLine.get(0).get("OVERRIDE_TOTAL_AMOUNT"));
        assertEquals(50.0, shippingLog.getPaymentAmount());
        assertEquals(100.0, mainLog.getPaymentAmount());                    // the gateway log's own line, as before
        assertFalse(CheckoutTax.isMarked(mainLog.getPaymentSpecificData()));
        verify(paymentLogRepository, never()).save(shippingLog);
    }

    @Test
    @DisplayName("a cart holding a shop line is never taxed here")
    void shopLinesAreLeftAlone() {
        taxOn();
        when(commercePlans.isCommerceInviteId("invite-ps-ship")).thenReturn(true);

        service.enrollMultiPackage(cart());

        assertEquals(150.0, extraDataPerLine.get(0).get("OVERRIDE_TOTAL_AMOUNT"));
        assertFalse(CheckoutTax.isMarked(mainLog.getPaymentSpecificData()));
    }

    @Test
    @DisplayName("what each line is worth to the learner's account is its line with tax")
    void lineAmountsSentOnAreTheTaxedOnes() {
        taxOn();
        ArgumentCaptor<LearnerEnrollRequestDTO> lines = ArgumentCaptor.forClass(LearnerEnrollRequestDTO.class);

        service.enrollMultiPackage(cart());

        verify(learnerEnrollRequestService, org.mockito.Mockito.times(2)).recordLearnerRequest(lines.capture(), anyMapOfObject());
        Map<String, Double> byLine = new HashMap<>();
        for (LearnerEnrollRequestDTO dto : lines.getAllValues()) {
            byLine.put(dto.getLearnerPackageSessionEnroll().getPackageSessionIds().get(0),
                    dto.getLearnerPackageSessionEnroll().getPaymentInitiationRequest().getAmount());
        }
        assertEquals(118.0, byLine.get("ps-book"));
        assertEquals(59.0, byLine.get("ps-ship"));
    }

    @Test
    @DisplayName("a cart of several courses is ONE payment: its logs share the main log's group")
    void aMultiCourseCartIsGroupedAsOnePayment() {
        taxOff();

        service.enrollMultiPackage(cart());

        verify(paymentLogService).assignPaymentGroup("log-book", List.of("log-book", "log-ship"));
    }

    @Test
    @DisplayName("a cart of one course has nothing to group")
    void aSingleCourseCartIsNotGrouped() {
        taxOff();
        MultiPackageLearnerEnrollRequestDTO single = cart();
        single.setLearnerPackageSessionEnrollments(new ArrayList<>(List.of(line("ps-book", "plan-book"))));
        single.getPaymentInitiationRequest().setAmount(100.0);

        service.enrollMultiPackage(single);

        verify(paymentLogService, never()).assignPaymentGroup(anyString(), any());
    }
}
