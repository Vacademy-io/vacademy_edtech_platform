package vacademy.io.admin_core_service.features.user_subscription.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.features.institute_learner.repository.StudentSessionInstituteGroupMappingRepository;
import vacademy.io.admin_core_service.features.user_subscription.dto.CouponVerificationRequestDTO;
import vacademy.io.admin_core_service.features.user_subscription.entity.CouponCode;
import vacademy.io.admin_core_service.features.user_subscription.entity.ReferralOption;
import vacademy.io.admin_core_service.features.user_subscription.repository.CouponCodeRepository;
import vacademy.io.admin_core_service.features.user_subscription.repository.ReferralOptionRepository;
import vacademy.io.admin_core_service.features.user_subscription.service.ReferralOptionService;

import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What the referral code check on the enrolment page answers, for each value of
 * {@code coupon.check.answer}.
 */
class CouponVerificationControllerAnswerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String INSTITUTE = "institute-1";
    private static final String PROGRAMME = "option-1";
    private static final String MEMBER = "member-1";
    private static final String CODE = "FRIEND10";
    private static final List<String> COURSE = List.of("ps-1");

    /** A code that can be used, answered with the source of the code. */
    private static final String USABLE_FULL =
            "{\"verified\":true,\"source_type\":\"USER\",\"source_id\":\"member-1\","
                    + "\"message\":\"Coupon code verified successfully\"}";
    /** The same answer with the source id left empty. */
    private static final String USABLE_MINIMAL =
            "{\"verified\":true,\"source_type\":\"USER\",\"source_id\":null,"
                    + "\"message\":\"Coupon code verified successfully\"}";

    private CouponCodeRepository coupons;
    private ReferralOptionRepository programmes;
    private StudentSessionInstituteGroupMappingRepository learners;
    private CouponVerificationController controller;

    @BeforeEach
    void setUp() {
        coupons = mock(CouponCodeRepository.class);
        programmes = mock(ReferralOptionRepository.class);
        learners = mock(StudentSessionInstituteGroupMappingRepository.class);
        controller = new CouponVerificationController();
        ReflectionTestUtils.setField(controller, "referralOptionService",
                new ReferralOptionService(programmes, coupons, learners, new ObjectMapper()));

        // A member of the institute with a referral code, and the institute's referral programme.
        when(coupons.findByCode(CODE)).thenReturn(Optional.of(coupon("USER", MEMBER, "ACTIVE")));
        when(programmes.findById(PROGRAMME)).thenReturn(Optional.of(programme(null)));
        when(learners.existsActiveLearnerInInstitute(MEMBER, INSTITUTE)).thenReturn(true);
    }

    private static CouponCode coupon(String sourceType, String sourceId, String status) {
        CouponCode coupon = new CouponCode();
        coupon.setId("c-" + sourceId);
        coupon.setCode(CODE);
        coupon.setSourceType(sourceType);
        coupon.setSourceId(sourceId);
        coupon.setStatus(status);
        coupon.setInstituteId(INSTITUTE);
        return coupon;
    }

    private static ReferralOption programme(String settingJson) {
        ReferralOption programme = new ReferralOption();
        programme.setId(PROGRAMME);
        programme.setSource("INSTITUTE");
        programme.setSourceId(INSTITUTE);
        programme.setStatus("ACTIVE");
        programme.setSettingJson(settingJson);
        return programme;
    }

    /** The answer as the page receives it. */
    private JsonNode answer(String code, String programmeId, List<String> course) {
        return JSON.valueToTree(controller.verifyCouponCode(code, programmeId,
                new CouponVerificationRequestDTO(course)).getBody());
    }

    /** The answer as the page receives it, with the switch on {@code value}. */
    private JsonNode answer(String value, String code, String programmeId, List<String> course) {
        controller.couponCheckAnswer = value;
        return answer(code, programmeId, course);
    }

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    /** A code that cannot be used is answered the same way with either value. */
    private void assertRefusedWithEitherValue(String message, String code, String programmeId, List<String> course) {
        JsonNode refused = JSON.createObjectNode().put("verified", false)
                .putNull("source_type").putNull("source_id").put("message", message);

        assertEquals(refused, answer("full", code, programmeId, course));
        assertEquals(refused, answer("minimal", code, programmeId, course));
    }

    @Test
    @DisplayName("with no value set, a referral code that can be used is answered as before")
    void answerIsUnchangedWithNoValueSet() throws Exception {
        assertEquals(json(USABLE_FULL), answer(CODE, PROGRAMME, COURSE));
    }

    @Test
    @DisplayName("full: a referral code that can be used is answered with its source type and source id")
    void fullAnswer() throws Exception {
        assertEquals(json(USABLE_FULL), answer("full", CODE, PROGRAMME, COURSE));
    }

    @Test
    @DisplayName("minimal: a referral code that can be used is answered verified, with the source id left empty")
    void minimalAnswer() throws Exception {
        JsonNode answer = answer("minimal", CODE, PROGRAMME, COURSE);

        assertEquals(json(USABLE_MINIMAL), answer);
        // The field stays in the answer, so a page that reads it finds it empty.
        assertTrue(answer.has("source_id"));
        assertTrue(answer.get("source_id").isNull());
        assertFalse(answer.toString().contains(MEMBER));
    }

    @Test
    @DisplayName("a programme for learners of the course only: a code that can be used is answered the same two ways")
    void programmeForLearnersOfTheCourse() throws Exception {
        when(programmes.findById(PROGRAMME))
                .thenReturn(Optional.of(programme("{\"allowAnyPackageSessionLearnerReferral\":false}")));
        when(learners.existsByUserIdAndStatusInAndPackageSessionIdIn(MEMBER, List.of("ACTIVE"), COURSE))
                .thenReturn(true);

        assertEquals(json(USABLE_FULL), answer("full", CODE, PROGRAMME, COURSE));
        assertEquals(json(USABLE_MINIMAL), answer("minimal", CODE, PROGRAMME, COURSE));
    }

    /** The body of the answer to the request the enrolment page sends. */
    private String answerToThePage(String value) throws Exception {
        controller.couponCheckAnswer = value;
        return MockMvcBuilders.standaloneSetup(controller).build()
                .perform(post("/admin-core-service/open/v1/user-subscription/verify")
                        .param("couponCode", CODE)
                        .param("referralOptionId", PROGRAMME)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"package_session_id\":[\"ps-1\"]}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    @DisplayName("the request the enrolment page sends, with no login, gets the same two answers")
    void requestOfTheEnrolmentPage() throws Exception {
        // The course in the request counts when the programme is for learners of the course only.
        when(programmes.findById(PROGRAMME))
                .thenReturn(Optional.of(programme("{\"allowAnyPackageSessionLearnerReferral\":false}")));
        when(learners.existsByUserIdAndStatusInAndPackageSessionIdIn(MEMBER, List.of("ACTIVE"), COURSE))
                .thenReturn(true);

        assertEquals(json(USABLE_FULL), json(answerToThePage("full")));

        String minimal = answerToThePage("minimal");
        assertEquals(json(USABLE_MINIMAL), json(minimal));
        assertTrue(minimal.contains("\"source_id\":null"), minimal);
        assertFalse(minimal.contains(MEMBER), minimal);
    }

    @Test
    @DisplayName("a coupon that is not a referral code is refused as before, with either value")
    void couponThatIsNotAReferralCode() {
        when(coupons.findByCode("SAVE10")).thenReturn(Optional.of(coupon("INSTITUTE", INSTITUTE, "ACTIVE")));

        assertRefusedWithEitherValue("Invalid coupon code or source type", "SAVE10", PROGRAMME, COURSE);
    }

    @Test
    @DisplayName("a code that does not exist is refused as before, with either value")
    void codeThatDoesNotExist() {
        when(coupons.findByCode("NOSUCH")).thenReturn(Optional.empty());

        assertRefusedWithEitherValue("Invalid coupon code or source type", "NOSUCH", PROGRAMME, COURSE);
    }

    @Test
    @DisplayName("a referral code that is no longer active is refused as before, with either value")
    void codeNoLongerActive() {
        when(coupons.findByCode(CODE)).thenReturn(Optional.of(coupon("USER", MEMBER, "INACTIVE")));

        assertRefusedWithEitherValue("This referral code is no longer active", CODE, PROGRAMME, COURSE);
    }

    @Test
    @DisplayName("a referral code of someone who is not a member of the institute is refused as before, with either value")
    void codeOfSomeoneOutsideTheInstitute() {
        when(learners.existsActiveLearnerInInstitute(MEMBER, INSTITUTE)).thenReturn(false);

        assertRefusedWithEitherValue("This referral code does not belong to a member of this institute",
                CODE, PROGRAMME, COURSE);
    }

    @Test
    @DisplayName("a referral programme that does not exist is refused as before, with either value")
    void programmeThatDoesNotExist() {
        when(programmes.findById("no-such-option")).thenReturn(Optional.empty());

        assertRefusedWithEitherValue("Referral option not found", CODE, "no-such-option", COURSE);
    }

    @Test
    @DisplayName("a programme for learners of the course only refuses as before, with either value")
    void programmeForLearnersOfTheCourseRefuses() {
        when(programmes.findById(PROGRAMME))
                .thenReturn(Optional.of(programme("{\"allowAnyPackageSessionLearnerReferral\":false}")));
        when(learners.existsByUserIdAndStatusInAndPackageSessionIdIn(MEMBER, List.of("ACTIVE"), COURSE))
                .thenReturn(false);

        assertRefusedWithEitherValue("No package session IDs provided", CODE, PROGRAMME, List.of());
        assertRefusedWithEitherValue("User does not have active status in any of the specified package sessions",
                CODE, PROGRAMME, COURSE);
    }

    @Test
    @DisplayName("only the value minimal changes the answer; any other value is read as full")
    void otherValuesAreReadAsFull() throws Exception {
        for (String value : Arrays.asList(null, "", " ", "FULL", "min", "log", "enforce", "true")) {
            assertEquals(json(USABLE_FULL), answer(value, CODE, PROGRAMME, COURSE), "value: " + value);
        }
        for (String value : List.of("minimal", "MINIMAL", " minimal ")) {
            assertEquals(json(USABLE_MINIMAL), answer(value, CODE, PROGRAMME, COURSE), "value: " + value);
        }
    }

    @Test
    @DisplayName("the value is full unless the deployment sets COUPON_CHECK_ANSWER")
    void fullUnlessTheDeploymentSaysOtherwise() throws Exception {
        Properties declared = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        assertEquals("${COUPON_CHECK_ANSWER:full}", declared.getProperty("coupon.check.answer"));
        Value read = CouponVerificationController.class.getDeclaredField("couponCheckAnswer")
                .getAnnotation(Value.class);
        assertEquals("${coupon.check.answer:full}", read.value());
        assertEquals("full", new CouponVerificationController().couponCheckAnswer);

        MockEnvironment deployment = new MockEnvironment();
        deployment.getPropertySources().addLast(new PropertiesPropertySource("application", declared));
        assertEquals("full", deployment.resolveRequiredPlaceholders(read.value()));
        deployment.setProperty("COUPON_CHECK_ANSWER", "minimal");
        assertEquals("minimal", deployment.resolveRequiredPlaceholders(read.value()));
    }
}
