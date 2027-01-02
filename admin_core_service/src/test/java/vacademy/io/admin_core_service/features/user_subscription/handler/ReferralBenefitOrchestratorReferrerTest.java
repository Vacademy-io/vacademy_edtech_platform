package vacademy.io.admin_core_service.features.user_subscription.handler;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import vacademy.io.admin_core_service.features.auth_service.service.AuthService;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.user_subscription.entity.CouponCode;
import vacademy.io.admin_core_service.features.user_subscription.entity.PaymentOption;
import vacademy.io.admin_core_service.features.user_subscription.entity.ReferralMapping;
import vacademy.io.admin_core_service.features.user_subscription.entity.ReferralOption;
import vacademy.io.admin_core_service.features.user_subscription.entity.UserPlan;
import vacademy.io.admin_core_service.features.user_subscription.repository.CouponCodeRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.ReferralMappingRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.ReferralOptionRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralOptionService;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Who a referral is credited to when someone enrols with a referral code: the member the code
 * belongs to, whoever the request names as the referrer.
 */
class ReferralBenefitOrchestratorReferrerTest {

    private static final String INSTITUTE = "institute-1";
    private static final String PROGRAMME = "option-1";
    private static final String MEMBER = "member-1";
    private static final String NEW_LEARNER = "learner-9";
    private static final String CODE = "FRIEND10";

    /** One reward for the member who referred, on every referral. */
    private static final String MEMBER_REWARD =
            "{\"tiers\":[{\"tierName\":\"every referral\",\"referralRange\":{\"min\":0},"
                    + "\"benefits\":[{\"type\":\"FLAT_DISCOUNT\",\"value\":{\"amount\":100.0}}]}]}";

    private ReferralMappingRepository referrals;
    private AuthService authService;
    private ReferralBenefitHandler reward;
    private ReferralBenefitOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        CouponCodeRepository coupons = mock(CouponCodeRepository.class);
        ReferralOptionRepository programmes = mock(ReferralOptionRepository.class);
        StudentSessionInstituteGroupMappingRepository learners =
                mock(StudentSessionInstituteGroupMappingRepository.class);
        ReferralBenefitHandlerFactory rewards = mock(ReferralBenefitHandlerFactory.class);
        referrals = mock(ReferralMappingRepository.class);
        authService = mock(AuthService.class);
        reward = mock(ReferralBenefitHandler.class);

        orchestrator = new ReferralBenefitOrchestrator();
        ReflectionTestUtils.setField(orchestrator, "referralMappingRepository", referrals);
        ReflectionTestUtils.setField(orchestrator, "benefitHandlerFactory", rewards);
        ReflectionTestUtils.setField(orchestrator, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(orchestrator, "referralOptionService",
                new ReferralOptionService(programmes, coupons, learners, new ObjectMapper()));
        ReflectionTestUtils.setField(orchestrator, "authService", authService);

        // A member of the institute with a referral code, and the institute's referral programme.
        CouponCode coupon = new CouponCode();
        coupon.setCode(CODE);
        coupon.setSourceType("USER");
        coupon.setSourceId(MEMBER);
        coupon.setStatus("ACTIVE");
        ReferralOption programme = new ReferralOption();
        programme.setId(PROGRAMME);
        programme.setSource("INSTITUTE");
        programme.setSourceId(INSTITUTE);
        programme.setStatus("ACTIVE");
        programme.setReferrerDiscountJson(MEMBER_REWARD);
        when(coupons.findByCode(CODE)).thenReturn(Optional.of(coupon));
        when(programmes.findById(PROGRAMME)).thenReturn(Optional.of(programme));
        when(learners.existsActiveLearnerInInstitute(MEMBER, INSTITUTE)).thenReturn(true);
        when(authService.getUsersFromAuthServiceByUserIds(List.of(MEMBER))).thenReturn(List.of(person(MEMBER)));
        when(referrals.save(any(ReferralMapping.class))).thenAnswer(call -> call.getArgument(0));
        when(rewards.getProcessor(any())).thenReturn(reward);
    }

    private static UserDTO person(String id) {
        UserDTO person = new UserDTO();
        person.setId(id);
        return person;
    }

    /**
     * Enrols a new learner on a free plan with the request the learner app sends, and returns
     * the referral that was recorded. {@code referRequest} is the app's refer_request.
     */
    private ReferralMapping enrolWith(String referRequest) throws Exception {
        LearnerEnrollRequestDTO request = new ObjectMapper().readValue(
                "{\"institute_id\":\"institute-1\",\"vendor_id\":\"STRIPE\","
                        + "\"learner_package_session_enroll\":{\"package_session_ids\":[\"ps-1\"],"
                        + "\"plan_id\":\"plan-1\",\"payment_option_id\":\"po-1\",\"enroll_invite_id\":\"invite-1\","
                        + "\"refer_request\":" + referRequest + "}}",
                LearnerEnrollRequestDTO.class);
        PaymentOption free = new PaymentOption();
        free.setType("FREE");
        free.setRequireApproval(false);
        UserPlan plan = new UserPlan();
        plan.setId("plan-1");

        orchestrator.processAllBenefits(request.getLearnerPackageSessionEnroll(), free, plan,
                person(NEW_LEARNER), INSTITUTE);

        ArgumentCaptor<ReferralMapping> recorded = ArgumentCaptor.forClass(ReferralMapping.class);
        verify(referrals).save(recorded.capture());
        return recorded.getValue();
    }

    /** The member's reward goes to the member the code belongs to. */
    private void assertMemberIsRewarded() {
        ArgumentCaptor<UserDTO> rewarded = ArgumentCaptor.forClass(UserDTO.class);
        verify(reward).processBenefit(any(), any(), any(), any(), any(), rewarded.capture(),
                eq(INSTITUTE), any(), eq("REFERRER"), eq("ACTIVE"));
        assertEquals(MEMBER, rewarded.getValue().getId());
    }

    @Test
    @DisplayName("an enrolment that names a referral code and no referrer credits the member the code belongs to")
    void noReferrerNamed() throws Exception {
        ReferralMapping referral = enrolWith(
                "{\"referrer_user_id\":null,\"referral_code\":\"FRIEND10\",\"referral_option_id\":\"option-1\"}");

        assertEquals(MEMBER, referral.getReferrerUserId());
        assertEquals(NEW_LEARNER, referral.getRefereeUserId());
        assertEquals(CODE, referral.getReferralCode());
        assertEquals("ACTIVE", referral.getStatus());
        assertMemberIsRewarded();
    }

    @Test
    @DisplayName("an enrolment whose request leaves the referrer out credits the member the code belongs to")
    void referrerLeftOut() throws Exception {
        ReferralMapping referral = enrolWith("{\"referral_code\":\"FRIEND10\",\"referral_option_id\":\"option-1\"}");

        assertEquals(MEMBER, referral.getReferrerUserId());
        assertEquals(NEW_LEARNER, referral.getRefereeUserId());
        assertMemberIsRewarded();
    }

    @Test
    @DisplayName("an enrolment that names someone else as the referrer still credits the member the code belongs to")
    void someoneElseNamed() throws Exception {
        ReferralMapping referral = enrolWith(
                "{\"referrer_user_id\":\"someone-else\",\"referral_code\":\"FRIEND10\",\"referral_option_id\":\"option-1\"}");

        assertEquals(MEMBER, referral.getReferrerUserId());
        assertEquals(NEW_LEARNER, referral.getRefereeUserId());
        assertMemberIsRewarded();
        verify(authService, never()).getUsersFromAuthServiceByUserIds(List.of("someone-else"));
    }

    @Test
    @DisplayName("an app that still names the code's owner as the referrer is credited the same way")
    void ownerNamed() throws Exception {
        ReferralMapping referral = enrolWith(
                "{\"referrer_user_id\":\"member-1\",\"referral_code\":\"FRIEND10\",\"referral_option_id\":\"option-1\"}");

        assertEquals(MEMBER, referral.getReferrerUserId());
        assertEquals(NEW_LEARNER, referral.getRefereeUserId());
        assertMemberIsRewarded();
    }
}
