package vacademy.io.admin_core_service.features.learner.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PostConstruct;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.stereotype.Component;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.learner.controller.LearnerEnrollRequestController;
import vacademy.io.admin_core_service.features.learner.controller.v2.AdminMultiPackageLearnerEnrollController;
import vacademy.io.admin_core_service.features.learner.controller.v2.MultiPackageLearnerEnrollController;
import vacademy.io.admin_core_service.features.learner.dto.v2.MultiPackageLearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollResponseDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.payment.dto.PaymentResponseDTO;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What the two enrol routes that need no login ({@code POST /v1/learner/enroll} and
 * {@code POST /v2/learner/enroll}) answer about the user, for each value of
 * {@code enrol.answer.existing-account}. The enrol services are mocked and answer with what the
 * enrol code builds: the user, the gateway's answer, the plan and, after a confirmed payment, a
 * login code. The test is in the package of {@link PublicEnrollAnswer} so that it can set the value
 * and write the note of a created account the way the enrol service does.
 */
class EnrolAnswerExistingAccountTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String INSTITUTE = "inst-1";
    private static final String ACCOUNT = "user-1";
    private static final String STORED_EMAIL = "asha.rao@example.com";
    private static final Map<String, Object> INVITE_MUST_BE_OPEN =
            Map.of(LearnerEnrollRequestService.ENFORCE_INVITE_AVAILABILITY, true);

    /** A stored account, as both routes answer for it with the value full (free enrolment). */
    private static final String EXISTING_ACCOUNT_FULL = "{\"user\":{"
            + "\"id\":\"user-1\",\"username\":\"asha.rao\",\"email\":\"asha.rao@example.com\","
            + "\"full_name\":\"Asha Rao\",\"address_line\":\"12 Lake Road\",\"city\":\"Pune\",\"region\":\"MH\","
            + "\"pin_code\":\"411001\",\"mobile_number\":\"919999999999\",\"date_of_birth\":631152000000,"
            + "\"gender\":\"FEMALE\",\"password\":null,\"profile_pic_file_id\":\"file-1\","
            + "\"roles\":[\"STUDENT\",\"ADMIN\"],\"last_login_time\":1766400000000,\"is_parent\":false,"
            + "\"linked_parent_id\":\"parent-1\",\"preferred_locale\":\"en-IN\",\"author_subtitle\":\"Author\","
            + "\"author_description\":\"Writes\",\"root_user\":true},"
            + "\"payment_response\":null,\"user_plan_id\":\"plan-1\"}";

    /** The same answer with the value minimal, for a request that carried no e-mail address. */
    private static final String EXISTING_ACCOUNT_MINIMAL = "{\"user\":{"
            + "\"id\":\"user-1\",\"username\":null,\"email\":null,"
            + "\"full_name\":null,\"address_line\":null,\"city\":null,\"region\":null,"
            + "\"pin_code\":null,\"mobile_number\":null,\"date_of_birth\":null,"
            + "\"gender\":null,\"password\":null,\"profile_pic_file_id\":null,"
            + "\"roles\":[],\"last_login_time\":null,\"is_parent\":null,"
            + "\"linked_parent_id\":null,\"preferred_locale\":null,\"author_subtitle\":null,"
            + "\"author_description\":null,\"root_user\":false},"
            + "\"payment_response\":null,\"user_plan_id\":\"plan-1\"}";

    /** Every value the stored account holds, as it would read in a body. */
    private static final List<String> STORED_VALUES = List.of("asha.rao", "Asha Rao", "12 Lake Road", "Pune",
            "411001", "919999999999", "631152000000", "FEMALE", "file-1", "STUDENT", "ADMIN", "1766400000000",
            "parent-1", "en-IN", "Author", "Writes");

    private LearnerEnrollRequestService enrolService;
    private MultiPackageLearnerEnrollService cartService;
    private PublicEnrollAnswer rule;
    private LearnerEnrollRequestController route5;
    private MultiPackageLearnerEnrollController route6;

    @BeforeEach
    void setUp() {
        enrolService = mock(LearnerEnrollRequestService.class);
        cartService = mock(MultiPackageLearnerEnrollService.class);
        rule = new PublicEnrollAnswer();

        route5 = new LearnerEnrollRequestController();
        ReflectionTestUtils.setField(route5, "learnerEnrollRequestService", enrolService);
        ReflectionTestUtils.setField(route5, "openLearnerEnrollService", mock(OpenLearnerEnrollService.class));
        ReflectionTestUtils.setField(route5, "additionalChargeValidator", mock(AdditionalChargeValidator.class));
        ReflectionTestUtils.setField(route5, "publicEnrollRoleGuard", mock(PublicEnrollRoleGuard.class));
        ReflectionTestUtils.setField(route5, "publicEnrollAnswer", rule);

        route6 = new MultiPackageLearnerEnrollController();
        ReflectionTestUtils.setField(route6, "multiPackageLearnerEnrollService", cartService);
        ReflectionTestUtils.setField(route6, "publicEnrollRoleGuard", mock(PublicEnrollRoleGuard.class));
        ReflectionTestUtils.setField(route6, "publicEnrollAnswer", rule);
    }

    // ---- what the enrol code answers with ---------------------------------------------------

    /** An account as auth-service answers for it when it finds one: every stored field, no password. */
    private static UserDTO storedAccount() {
        UserDTO user = new UserDTO();
        user.setId(ACCOUNT);
        user.setUsername("asha.rao");
        user.setEmail(STORED_EMAIL);
        user.setFullName("Asha Rao");
        user.setAddressLine("12 Lake Road");
        user.setCity("Pune");
        user.setRegion("MH");
        user.setPinCode("411001");
        user.setMobileNumber("919999999999");
        user.setDateOfBirth(new Date(631152000000L));
        user.setGender("FEMALE");
        user.setRootUser(true);
        user.setProfilePicFileId("file-1");
        user.setRoles(new ArrayList<>(List.of("STUDENT", "ADMIN")));
        user.setLastLoginTime(new Date(1766400000000L));
        user.setIsParent(false);
        user.setLinkedParentId("parent-1");
        user.setPreferredLocale("en-IN");
        user.setAuthorSubtitle("Author");
        user.setAuthorDescription("Writes");
        return user;
    }

    /** An account the call created: the answer also carries its first password. */
    private static UserDTO createdAccount() {
        UserDTO user = new UserDTO();
        user.setId("user-new");
        user.setUsername("ravi4821");
        user.setEmail("ravi@example.com");
        user.setFullName("Ravi Kumar");
        user.setMobileNumber("918888888888");
        user.setRootUser(true);
        user.setPassword("first-pass-1");
        user.setRoles(new ArrayList<>(List.of("STUDENT")));
        user.setIsParent(false);
        return user;
    }

    /** A free enrolment: the user and the plan. */
    private static LearnerEnrollResponseDTO freeEnrolment(UserDTO user) {
        LearnerEnrollResponseDTO answer = new LearnerEnrollResponseDTO();
        answer.setUser(user);
        answer.setUserPlanId("plan-1");
        return answer;
    }

    /** A paid enrolment: the user, the order the gateway opened and the plan. */
    private static LearnerEnrollResponseDTO paidEnrolment(UserDTO user) {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("razorpayOrderId", "order_1");
        order.put("razorpayKeyId", "key_1");
        order.put("amount", 499.0);
        order.put("notes", null);
        PaymentResponseDTO payment = new PaymentResponseDTO();
        payment.setOrderId("log-1");
        payment.setStatus("PAYMENT_PENDING");
        payment.setMessage("Order created");
        payment.setResponseData(order);
        LearnerEnrollResponseDTO answer = new LearnerEnrollResponseDTO();
        answer.setUser(user);
        answer.setPaymentResponse(payment);
        answer.setUserPlanId("plan-1");
        return answer;
    }

    /** A confirmed payment: the user, the paid order, the plan and a login code. */
    private static LearnerEnrollResponseDTO confirmedPayment(UserDTO user, String loginCode) {
        Map<String, Object> paid = new LinkedHashMap<>();
        paid.put("paymentStatus", "PAID");
        paid.put("gatewayOrderId", "order_1");
        paid.put("amount", 499.0);
        PaymentResponseDTO payment = new PaymentResponseDTO();
        payment.setOrderId("log-1");
        payment.setResponseData(paid);
        LearnerEnrollResponseDTO answer = new LearnerEnrollResponseDTO();
        answer.setUser(user);
        answer.setPaymentResponse(payment);
        answer.setUserPlanId("plan-1");
        answer.setLoginCode(loginCode);
        return answer;
    }

    /** Answers the enrol code can build, each made anew on every call. */
    private static Map<String, Supplier<LearnerEnrollResponseDTO>> representativeAnswers() {
        Map<String, Supplier<LearnerEnrollResponseDTO>> answers = new LinkedHashMap<>();
        answers.put("free enrolment of a stored account", () -> freeEnrolment(storedAccount()));
        answers.put("paid enrolment of a stored account", () -> paidEnrolment(storedAccount()));
        answers.put("free enrolment of a new account", () -> freeEnrolment(createdAccount()));
        answers.put("paid enrolment of a new account", () -> paidEnrolment(createdAccount()));
        answers.put("confirmed payment with a login code", () -> confirmedPayment(storedAccount(), "code-1"));
        answers.put("confirmed payment without a login code", () -> confirmedPayment(storedAccount(), null));
        answers.put("an answer without a user", () -> freeEnrolment(null));
        answers.put("an account with no role list", () -> {
            UserDTO user = storedAccount();
            user.setRoles(null);
            return freeEnrolment(user);
        });
        answers.put("an empty answer", LearnerEnrollResponseDTO::new);
        return answers;
    }

    // ---- the mocked enrol services -----------------------------------------------------------

    /** As the enrol service does, the request's user is replaced by the account before it answers. */
    private static LearnerEnrollResponseDTO answered(LearnerEnrollRequestDTO request, LearnerEnrollResponseDTO answer) {
        if (answer != null && answer.getUser() != null) {
            request.setUser(answer.getUser());
        }
        return answer;
    }

    /**
     * The service of route 5 answers with {@code answer}. Asked to note a created account, it
     * notes {@code createdId} (null: it found the account, and notes nothing).
     */
    private void enrolServiceAnswers(Supplier<LearnerEnrollResponseDTO> answer, String createdId) {
        when(enrolService.recordLearnerRequest(any(LearnerEnrollRequestDTO.class), anyMap()))
                .thenAnswer(call -> answered(call.getArgument(0), answer.get()));
        when(enrolService.recordLearnerRequest(any(LearnerEnrollRequestDTO.class), anyMap(),
                any(EnrollAccountOrigin.class)))
                .thenAnswer(call -> {
                    if (createdId != null) {
                        call.getArgument(2, EnrollAccountOrigin.class).accountCreated(createdId);
                    }
                    return answered(call.getArgument(0), answer.get());
                });
    }

    /** The same for the service of route 6. */
    private void cartServiceAnswers(Supplier<LearnerEnrollResponseDTO> answer, String createdId) {
        when(cartService.enrollMultiPackage(any(MultiPackageLearnerEnrollRequestDTO.class)))
                .thenAnswer(call -> {
                    LearnerEnrollResponseDTO built = answer.get();
                    if (built != null && built.getUser() != null) {
                        call.getArgument(0, MultiPackageLearnerEnrollRequestDTO.class).setUser(built.getUser());
                    }
                    return built;
                });
        when(cartService.enrollMultiPackage(any(MultiPackageLearnerEnrollRequestDTO.class),
                any(EnrollAccountOrigin.class)))
                .thenAnswer(call -> {
                    if (createdId != null) {
                        call.getArgument(1, EnrollAccountOrigin.class).accountCreated(createdId);
                    }
                    LearnerEnrollResponseDTO built = answer.get();
                    if (built != null && built.getUser() != null) {
                        call.getArgument(0, MultiPackageLearnerEnrollRequestDTO.class).setUser(built.getUser());
                    }
                    return built;
                });
    }

    // ---- the requests ------------------------------------------------------------------------

    /** What a person typed into an enrol form: no id, any of the three contact fields. */
    private static UserDTO typed(String email, String mobileNumber, String username) {
        UserDTO user = new UserDTO();
        user.setEmail(email);
        user.setMobileNumber(mobileNumber);
        user.setUsername(username);
        user.setFullName("Typed Name");
        user.setPassword("typed-pass");
        user.setRoles(new ArrayList<>(List.of("STUDENT")));
        return user;
    }

    private static LearnerEnrollRequestDTO request5(UserDTO user) {
        LearnerEnrollRequestDTO request = new LearnerEnrollRequestDTO();
        request.setInstituteId(INSTITUTE);
        request.setUser(user);
        return request;
    }

    private static MultiPackageLearnerEnrollRequestDTO request6(UserDTO user) {
        MultiPackageLearnerEnrollRequestDTO request = new MultiPackageLearnerEnrollRequestDTO();
        request.setInstituteId(INSTITUTE);
        request.setUser(user);
        return request;
    }

    /** The answer of route 5 as the page receives it, with the switch on {@code value}. */
    private JsonNode answer5(String value, UserDTO typed) {
        rule.enrolAnswerExistingAccount = value;
        return JSON.valueToTree(route5.enrollLearner(request5(typed)).getBody());
    }

    /** The answer of route 6 as the page receives it, with the switch on {@code value}. */
    private JsonNode answer6(String value, UserDTO typed) {
        rule.enrolAnswerExistingAccount = value;
        return JSON.valueToTree(route6.enrollMultiPackage(request6(typed)).getBody());
    }

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    private static JsonNode tree(Object value) {
        return JSON.valueToTree(value);
    }

    /** The user of a minimal answer: every key a user has, empty but for what is named. */
    private static JsonNode minimalUser(String id, String email, boolean rolesAreAList) {
        ObjectNode user = JSON.valueToTree(new UserDTO());
        user.put("id", id);
        if (email != null) {
            user.put("email", email);
        }
        if (rolesAreAList) {
            user.putArray("roles");
        }
        return user;
    }

    private static JsonNode without(JsonNode answer, String key) {
        ObjectNode copy = answer.deepCopy();
        copy.remove(key);
        return copy;
    }

    private static TreeSet<String> keys(JsonNode node) {
        TreeSet<String> keys = new TreeSet<>();
        for (Iterator<String> names = node.fieldNames(); names.hasNext(); ) {
            keys.add(names.next());
        }
        return keys;
    }

    // ---- full ----------------------------------------------------------------------------------

    @Test
    @DisplayName("full, and no value set: both routes answer with what the enrol code builds, key for key")
    void fullAnswersWithWhatTheEnrolCodeBuilds() {
        for (Map.Entry<String, Supplier<LearnerEnrollResponseDTO>> built : representativeAnswers().entrySet()) {
            // A note that names the account as created changes nothing either.
            enrolServiceAnswers(built.getValue(), "user-new");
            cartServiceAnswers(built.getValue(), "user-new");
            JsonNode asBuilt = tree(built.getValue().get());

            for (String value : Arrays.asList("full", null)) {
                if (value == null) {
                    // No value set: the field as the class declares it.
                    rule.enrolAnswerExistingAccount = new PublicEnrollAnswer().enrolAnswerExistingAccount;
                } else {
                    rule.enrolAnswerExistingAccount = value;
                }
                String what = built.getKey() + ", value " + value;
                assertEquals(asBuilt, tree(route5.enrollLearner(request5(typed(STORED_EMAIL, null, null))).getBody()),
                        "route 5, " + what);
                assertEquals(asBuilt, tree(route6.enrollMultiPackage(request6(typed(STORED_EMAIL, null, null)))
                        .getBody()), "route 6, " + what);
            }
        }
        // Only the calls that take no note were made.
        verify(enrolService, never()).recordLearnerRequest(any(), anyMap(), any());
        verify(cartService, never()).enrollMultiPackage(any(), any());
    }

    @Test
    @DisplayName("full: the route hands on the service's own answer, and calls the service without a note")
    void fullHandsOnTheServicesOwnAnswer() {
        LearnerEnrollResponseDTO built = paidEnrolment(storedAccount());
        LearnerEnrollRequestDTO request = request5(typed(null, "919999999999", null));
        when(enrolService.recordLearnerRequest(same(request), eq(INVITE_MUST_BE_OPEN))).thenReturn(built);
        MultiPackageLearnerEnrollRequestDTO cart = request6(typed(null, "919999999999", null));
        when(cartService.enrollMultiPackage(same(cart))).thenReturn(built);
        rule.enrolAnswerExistingAccount = "full";

        assertSame(built, route5.enrollLearner(request).getBody());
        assertSame(built, route6.enrollMultiPackage(cart).getBody());

        assertEquals(tree(paidEnrolment(storedAccount())), tree(built));
        verify(enrolService).recordLearnerRequest(same(request), eq(INVITE_MUST_BE_OPEN));
        verify(enrolService, never()).recordLearnerRequest(any(), anyMap(), any());
        verify(cartService).enrollMultiPackage(same(cart));
        verify(cartService, never()).enrollMultiPackage(any(), any());
    }

    @Test
    @DisplayName("full: a stored account is answered with every stored field, null where a field is empty, no login_code key")
    void fullAnswerOfAStoredAccountInSoManyWords() throws Exception {
        enrolServiceAnswers(() -> freeEnrolment(storedAccount()), null);
        cartServiceAnswers(() -> freeEnrolment(storedAccount()), null);

        assertEquals(json(EXISTING_ACCOUNT_FULL), answer5("full", typed(null, "919999999999", null)));
        assertEquals(json(EXISTING_ACCOUNT_FULL), answer6("full", typed(null, "919999999999", null)));
    }

    // ---- minimal: an account that existed ---------------------------------------------------

    @Test
    @DisplayName("minimal: an account that existed is answered with its id; every other field reads as never filled")
    void minimalAnswersAStoredAccountWithItsIdOnly() throws Exception {
        enrolServiceAnswers(() -> freeEnrolment(storedAccount()), null);
        cartServiceAnswers(() -> freeEnrolment(storedAccount()), null);
        // Only a phone number was typed. The mocked service puts the account in the request's
        // place, as the enrol service does: the stored address must not count as typed.
        Supplier<UserDTO> phoneOnly = () -> typed(null, "919999999999", null);

        assertEquals(json(EXISTING_ACCOUNT_FULL), answer5("full", phoneOnly.get()));
        assertEquals(json(EXISTING_ACCOUNT_FULL), answer6("full", phoneOnly.get()));

        JsonNode minimal5 = answer5("minimal", phoneOnly.get());
        JsonNode minimal6 = answer6("minimal", phoneOnly.get());
        assertEquals(json(EXISTING_ACCOUNT_MINIMAL), minimal5);
        assertEquals(json(EXISTING_ACCOUNT_MINIMAL), minimal6);
        assertEquals(minimalUser(ACCOUNT, null, true), minimal5.get("user"));
        for (String stored : STORED_VALUES) {
            assertTrue(json(EXISTING_ACCOUNT_FULL).toString().contains(stored), stored);
            assertFalse(minimal5.toString().contains(stored), stored);
            assertFalse(minimal6.toString().contains(stored), stored);
        }
        assertFalse(minimal5.toString().contains("example.com"));
        // The typed name and password are not echoed either.
        assertFalse(minimal5.toString().contains("Typed Name"));
        assertFalse(minimal5.toString().contains("typed-pass"));
    }

    @Test
    @DisplayName("minimal: no key is added and none is dropped, in the user or beside it")
    void minimalKeepsTheShape() {
        for (Map.Entry<String, Supplier<LearnerEnrollResponseDTO>> built : representativeAnswers().entrySet()) {
            enrolServiceAnswers(built.getValue(), null);
            cartServiceAnswers(built.getValue(), null);
            JsonNode full = answer5("full", typed(null, null, "asha.rao"));
            for (JsonNode minimal : List.of(answer5("minimal", typed(null, null, "asha.rao")),
                    answer6("minimal", typed(null, null, "asha.rao")))) {
                assertEquals(keys(full), keys(minimal), built.getKey());
                // Everything beside the user is the same, null against absent included.
                assertEquals(without(full, "user"), without(minimal, "user"), built.getKey());
                if (full.get("user") == null || full.get("user").isNull()) {
                    assertEquals(full, minimal, built.getKey());
                    continue;
                }
                assertTrue(minimal.get("user").isObject(), built.getKey());
                assertEquals(keys(full.get("user")), keys(minimal.get("user")), built.getKey());
                assertEquals(keys(tree(new UserDTO())), keys(minimal.get("user")), built.getKey());
                // A role list stays a list, an absent one stays null.
                assertEquals(full.get("user").get("roles").isArray(), minimal.get("user").get("roles").isArray(),
                        built.getKey());
                assertEquals(full.get("user").get("roles").isNull(), minimal.get("user").get("roles").isNull(),
                        built.getKey());
                assertEquals(full.get("user").get("id"), minimal.get("user").get("id"), built.getKey());
            }
        }
    }

    @Test
    @DisplayName("minimal: the e-mail address is answered only when the request carried the stored one, and then as typed")
    void minimalAnswersTheTypedEmailWhenItIsTheStoredOne() {
        enrolServiceAnswers(() -> freeEnrolment(storedAccount()), null);
        cartServiceAnswers(() -> freeEnrolment(storedAccount()), null);

        // Typed as stored, in other letter case, with spaces around it: answered as typed.
        for (String same : List.of(STORED_EMAIL, "Asha.Rao@Example.COM", "  asha.rao@example.com ")) {
            assertEquals(STORED_EMAIL, answer5("full", typed(same, null, null)).get("user").get("email").asText());
            assertEquals(minimalUser(ACCOUNT, same, true), answer5("minimal", typed(same, null, null)).get("user"));
            assertEquals(minimalUser(ACCOUNT, same, true), answer6("minimal", typed(same, null, null)).get("user"));
        }
        // Another address, a part of the stored one, an empty one, none at all: not answered.
        for (String other : Arrays.asList("someone.else@example.com", "sha.rao@example.com", "asha.rao", "", "  ",
                null)) {
            assertEquals(STORED_EMAIL, answer5("full", typed(other, "919999999999", "asha.rao"))
                    .get("user").get("email").asText());
            assertEquals(STORED_EMAIL, answer6("full", typed(other, "919999999999", "asha.rao"))
                    .get("user").get("email").asText());
            assertEquals(minimalUser(ACCOUNT, null, true),
                    answer5("minimal", typed(other, "919999999999", "asha.rao")).get("user"), "typed: " + other);
            assertEquals(minimalUser(ACCOUNT, null, true),
                    answer6("minimal", typed(other, "919999999999", "asha.rao")).get("user"), "typed: " + other);
        }
    }

    @Test
    @DisplayName("minimal: an account that stores no e-mail address is answered without one, whatever was typed")
    void minimalAnswersNoEmailForAnAccountWithoutOne() {
        Supplier<LearnerEnrollResponseDTO> noEmail = () -> {
            UserDTO account = storedAccount();
            account.setEmail(null);
            return freeEnrolment(account);
        };
        enrolServiceAnswers(noEmail, null);

        assertTrue(answer5("full", typed("asha.rao@example.com", null, null)).get("user").get("email").isNull());
        assertEquals("asha.rao", answer5("full", typed("asha.rao@example.com", null, null))
                .get("user").get("username").asText());
        assertEquals(minimalUser(ACCOUNT, null, true),
                answer5("minimal", typed("asha.rao@example.com", null, null)).get("user"));
    }

    @Test
    @DisplayName("minimal: a request with no user of its own (route 6 with a userId) is answered with the id only")
    void minimalAnswersARequestByUserIdWithTheIdOnly() {
        cartServiceAnswers(() -> paidEnrolment(storedAccount()), null);
        Function<String, JsonNode> byUserId = value -> {
            rule.enrolAnswerExistingAccount = value;
            MultiPackageLearnerEnrollRequestDTO request = request6(null);
            request.setUserId(ACCOUNT);
            return tree(route6.enrollMultiPackage(request).getBody());
        };

        assertEquals(tree(paidEnrolment(storedAccount())), byUserId.apply("full"));

        JsonNode minimal = byUserId.apply("minimal");
        assertEquals(minimalUser(ACCOUNT, null, true), minimal.get("user"));
        assertEquals(tree(paidEnrolment(storedAccount())).get("payment_response"), minimal.get("payment_response"));
    }

    @Test
    @DisplayName("minimal: everything beside the user is answered as with full: the gateway's answer, the plan, the login code")
    void minimalLeavesTheRestOfTheAnswerAlone() {
        enrolServiceAnswers(() -> confirmedPayment(storedAccount(), "code-1"), null);
        cartServiceAnswers(() -> paidEnrolment(storedAccount()), null);

        JsonNode full = answer5("full", typed(STORED_EMAIL, null, null));
        JsonNode minimal = answer5("minimal", typed(STORED_EMAIL, null, null));
        assertEquals("code-1", full.get("login_code").asText());
        assertEquals("asha.rao", full.get("user").get("username").asText());
        assertEquals(without(full, "user"), without(minimal, "user"));
        assertEquals("code-1", minimal.get("login_code").asText());
        assertEquals("PAID", minimal.get("payment_response").get("response_data").get("paymentStatus").asText());
        assertEquals("plan-1", minimal.get("user_plan_id").asText());
        assertEquals(minimalUser(ACCOUNT, STORED_EMAIL, true), minimal.get("user"));

        JsonNode fullCart = answer6("full", typed(STORED_EMAIL, null, null));
        JsonNode minimalCart = answer6("minimal", typed(STORED_EMAIL, null, null));
        assertEquals(without(fullCart, "user"), without(minimalCart, "user"));
        assertEquals("order_1", minimalCart.get("payment_response").get("response_data").get("razorpayOrderId").asText());
        assertTrue(minimalCart.get("payment_response").get("response_data").get("notes").isNull());
        assertFalse(minimalCart.has("login_code"));
        assertFalse(fullCart.has("login_code"));
    }

    @Test
    @DisplayName("minimal: the account object the enrol code holds is not changed")
    void minimalDoesNotChangeTheAccountTheEnrolCodeHolds() {
        UserDTO held = storedAccount();
        LearnerEnrollResponseDTO built = freeEnrolment(held);
        when(enrolService.recordLearnerRequest(any(LearnerEnrollRequestDTO.class), anyMap(),
                any(EnrollAccountOrigin.class))).thenReturn(built);
        rule.enrolAnswerExistingAccount = "minimal";

        LearnerEnrollResponseDTO body = route5.enrollLearner(request5(typed(STORED_EMAIL, null, null))).getBody();

        assertNotNull(body);
        assertNull(body.getUser().getUsername());
        assertEquals(tree(storedAccount()), tree(held));
    }

    // ---- minimal: an account the call created ------------------------------------------------

    @Test
    @DisplayName("minimal: an account the call created is answered as with full, with its username and first password")
    void minimalAnswersACreatedAccountInFull() {
        for (Supplier<LearnerEnrollResponseDTO> built : List.<Supplier<LearnerEnrollResponseDTO>>of(
                () -> freeEnrolment(createdAccount()), () -> paidEnrolment(createdAccount()))) {
            enrolServiceAnswers(built, "user-new");
            cartServiceAnswers(built, "user-new");
            JsonNode asBuilt = tree(built.get());

            for (JsonNode answer : List.of(answer5("full", typed("ravi@example.com", null, null)),
                    answer5("minimal", typed("ravi@example.com", null, null)),
                    answer6("full", typed("ravi@example.com", null, null)),
                    answer6("minimal", typed("ravi@example.com", null, null)))) {
                assertEquals(asBuilt, answer);
                assertEquals("ravi4821", answer.get("user").get("username").asText());
                assertEquals("first-pass-1", answer.get("user").get("password").asText());
            }
        }
        verify(enrolService, times(2)).recordLearnerRequest(any(), eq(INVITE_MUST_BE_OPEN), any());
        verify(cartService, times(2)).enrollMultiPackage(any(), any());
    }

    @Test
    @DisplayName("minimal: only the account the note names counts as created; without a note, or with another id, it existed")
    void minimalTreatsAnAccountWithoutANoteAsOneThatExisted() {
        Supplier<LearnerEnrollResponseDTO> built = () -> freeEnrolment(createdAccount());
        JsonNode asBuilt = tree(built.get());

        // The same answer, password and all, but nothing says this call created the account.
        enrolServiceAnswers(built, null);
        cartServiceAnswers(built, null);
        assertEquals(asBuilt, answer5("full", typed(null, "918888888888", null)));
        assertEquals(minimalUser("user-new", null, true), answer5("minimal", typed(null, "918888888888", null)).get("user"));
        assertEquals(minimalUser("user-new", null, true), answer6("minimal", typed(null, "918888888888", null)).get("user"));

        // A note about another account than the one that is answered.
        enrolServiceAnswers(built, "some-other-user");
        cartServiceAnswers(built, "some-other-user");
        assertEquals(asBuilt, answer5("full", typed(null, "918888888888", null)));
        assertEquals(minimalUser("user-new", null, true), answer5("minimal", typed(null, "918888888888", null)).get("user"));
        assertEquals(minimalUser("user-new", null, true), answer6("minimal", typed(null, "918888888888", null)).get("user"));
    }

    @Test
    @DisplayName("the rule itself: no note, an empty note and a null answer")
    void theRuleWithoutANote() {
        rule.enrolAnswerExistingAccount = "minimal";
        UserDTO requestUser = typed(STORED_EMAIL, null, null);

        assertNull(rule.withExistingAccountReduced(null, new EnrollAccountOrigin(), requestUser, STORED_EMAIL));
        LearnerEnrollResponseDTO noUser = new LearnerEnrollResponseDTO();
        assertSame(noUser, rule.withExistingAccountReduced(noUser, new EnrollAccountOrigin(), requestUser, STORED_EMAIL));
        assertNull(noUser.getUser());

        assertEquals(minimalUser(ACCOUNT, STORED_EMAIL, true), tree(rule.withExistingAccountReduced(
                freeEnrolment(storedAccount()), null, requestUser, STORED_EMAIL).getUser()));
        assertEquals(minimalUser(ACCOUNT, STORED_EMAIL, true), tree(rule.withExistingAccountReduced(
                freeEnrolment(storedAccount()), new EnrollAccountOrigin(), requestUser, STORED_EMAIL).getUser()));

        EnrollAccountOrigin created = new EnrollAccountOrigin();
        created.accountCreated(ACCOUNT);
        assertEquals(tree(storedAccount()), tree(rule.withExistingAccountReduced(
                freeEnrolment(storedAccount()), created, requestUser, STORED_EMAIL).getUser()));
        assertTrue(created.createdInThisCall(ACCOUNT));
        assertFalse(created.createdInThisCall("user-2"));
        assertFalse(created.createdInThisCall(null));
        assertFalse(new EnrollAccountOrigin().createdInThisCall(ACCOUNT));
        assertFalse(new EnrollAccountOrigin().createdInThisCall(null));
        EnrollAccountOrigin noId = new EnrollAccountOrigin();
        noId.accountCreated(null);
        assertFalse(noId.createdInThisCall(null));
    }

    @Test
    @DisplayName("minimal: an answer that carries the request's own user holds no stored address, so none is answered")
    void minimalAnswersNoEmailWhenTheAnswerIsTheRequestsOwnUser() {
        // A payment confirmation of a request that carried a user id answers with that user as typed.
        UserDTO typed = typed("typed@example.com", null, null);
        typed.setId("typed-id");
        when(enrolService.recordLearnerRequest(any(LearnerEnrollRequestDTO.class), anyMap()))
                .thenAnswer(call -> confirmedPayment(call.getArgument(0, LearnerEnrollRequestDTO.class).getUser(), null));
        when(enrolService.recordLearnerRequest(any(LearnerEnrollRequestDTO.class), anyMap(),
                any(EnrollAccountOrigin.class)))
                .thenAnswer(call -> confirmedPayment(call.getArgument(0, LearnerEnrollRequestDTO.class).getUser(), null));

        JsonNode full = answer5("full", typed);
        assertEquals("typed@example.com", full.get("user").get("email").asText());
        assertEquals("typed-pass", full.get("user").get("password").asText());
        assertEquals("Typed Name", full.get("user").get("full_name").asText());

        JsonNode minimal = answer5("minimal", typed);
        assertEquals(minimalUser("typed-id", null, true), minimal.get("user"));
        assertEquals(without(full, "user"), without(minimal, "user"));
    }

    // ---- the switch ----------------------------------------------------------------------------

    @Test
    @DisplayName("only the value minimal changes the answer; any other value is read as full")
    void otherValuesAreReadAsFull() throws Exception {
        enrolServiceAnswers(() -> freeEnrolment(storedAccount()), null);
        cartServiceAnswers(() -> freeEnrolment(storedAccount()), null);

        for (String value : Arrays.asList(null, "", " ", "FULL", "min", "log", "enforce", "true", "off")) {
            assertEquals(json(EXISTING_ACCOUNT_FULL), answer5(value, typed(null, "919999999999", null)), "value: " + value);
            assertEquals(json(EXISTING_ACCOUNT_FULL), answer6(value, typed(null, "919999999999", null)), "value: " + value);
            assertFalse(rule.minimal(), "value: " + value);
        }
        for (String value : List.of("minimal", "MINIMAL", " minimal ")) {
            assertEquals(json(EXISTING_ACCOUNT_MINIMAL), answer5(value, typed(null, "919999999999", null)), "value: " + value);
            assertEquals(json(EXISTING_ACCOUNT_MINIMAL), answer6(value, typed(null, "919999999999", null)), "value: " + value);
            assertTrue(rule.minimal(), "value: " + value);
        }
    }

    @Test
    @DisplayName("the value is full unless the deployment sets ENROL_ANSWER_EXISTING_ACCOUNT")
    void fullUnlessTheDeploymentSaysOtherwise() throws Exception {
        Properties declared = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        assertEquals("${ENROL_ANSWER_EXISTING_ACCOUNT:full}", declared.getProperty("enrol.answer.existing-account"));
        Value read = PublicEnrollAnswer.class.getDeclaredField("enrolAnswerExistingAccount").getAnnotation(Value.class);
        assertEquals("${enrol.answer.existing-account:full}", read.value());
        assertEquals("full", new PublicEnrollAnswer().enrolAnswerExistingAccount);
        assertFalse(new PublicEnrollAnswer().minimal());

        MockEnvironment deployment = new MockEnvironment();
        deployment.getPropertySources().addLast(new PropertiesPropertySource("application", declared));
        assertEquals("full", deployment.resolveRequiredPlaceholders(read.value()));
        deployment.setProperty("ENROL_ANSWER_EXISTING_ACCOUNT", "minimal");
        assertEquals("minimal", deployment.resolveRequiredPlaceholders(read.value()));
    }

    @Test
    @DisplayName("the value in use is written once when the service starts, and nothing is written per request")
    void theValueIsWrittenAtStartup() throws Exception {
        assertTrue(PublicEnrollAnswer.class.isAnnotationPresent(Component.class));
        assertTrue(PublicEnrollAnswer.class.getDeclaredMethod("logSetting").isAnnotationPresent(PostConstruct.class));
        enrolServiceAnswers(() -> freeEnrolment(storedAccount()), null);

        Logger logger = (Logger) LoggerFactory.getLogger(PublicEnrollAnswer.class);
        Level before = logger.getLevel();
        ListAppender<ILoggingEvent> written = new ListAppender<>();
        written.start();
        logger.setLevel(Level.TRACE);
        logger.addAppender(written);
        try {
            for (String[] valueAndLine : new String[][] {{"full", "full"}, {"minimal", "minimal"},
                    {" MINIMAL ", "minimal"}, {"anything else", "full"}, {null, "full"}}) {
                written.list.clear();
                rule.enrolAnswerExistingAccount = valueAndLine[0];
                rule.logSetting();
                assertEquals(1, written.list.size());
                assertEquals(Level.INFO, written.list.get(0).getLevel());
                assertEquals("Enrol answer about an account that already existed: enrol.answer.existing-account="
                        + valueAndLine[1] + ".", written.list.get(0).getFormattedMessage());
            }
            written.list.clear();
            answer5("full", typed(STORED_EMAIL, null, null));
            answer5("minimal", typed(STORED_EMAIL, null, null));
            assertEquals(List.of(), written.list);
        } finally {
            logger.detachAppender(written);
            logger.setLevel(before);
        }
    }

    // ---- the requests the pages send ---------------------------------------------------------

    private static final String INVITE_FORM_REQUEST = "{\"user\":{\"email\":\"Asha.Rao@example.com\","
            + "\"full_name\":\"Asha Rao\",\"mobile_number\":\"919999999999\",\"password\":\"typed-pass\","
            + "\"roles\":[\"STUDENT\"],\"root_user\":false},\"institute_id\":\"inst-1\","
            + "\"learner_package_session_enroll\":{\"package_session_ids\":[\"ps-1\"],\"plan_id\":\"plan-1\","
            + "\"payment_option_id\":\"option-1\",\"enroll_invite_id\":\"invite-1\","
            + "\"payment_initiation_request\":{\"amount\":499.0,\"currency\":\"INR\",\"vendor\":\"RAZORPAY\"}}}";

    private static final String CART_REQUEST = "{\"user\":{\"email\":\"Asha.Rao@example.com\","
            + "\"full_name\":\"Asha Rao\",\"mobile_number\":\"919999999999\",\"roles\":[\"STUDENT\"]},"
            + "\"institute_id\":\"inst-1\",\"enrollment_type\":\"BUY\","
            + "\"learner_package_session_enrollments\":[{\"package_session_id\":\"ps-1\",\"plan_id\":\"plan-1\","
            + "\"payment_option_id\":\"option-1\",\"enroll_invite_id\":\"invite-1\",\"requested_quantity\":1}],"
            + "\"payment_initiation_request\":{\"amount\":499.0,\"currency\":\"INR\",\"vendor\":\"RAZORPAY\"}}";

    private String bodyOf(Object controller, String path, String request, String value) throws Exception {
        rule.enrolAnswerExistingAccount = value;
        return MockMvcBuilders.standaloneSetup(controller).build()
                .perform(post(path).contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    @DisplayName("the requests the invite form and the cart send, with no login, get the same two answers")
    void requestsOfThePages() throws Exception {
        enrolServiceAnswers(() -> paidEnrolment(storedAccount()), null);
        cartServiceAnswers(() -> paidEnrolment(storedAccount()), null);
        JsonNode asBuilt = tree(paidEnrolment(storedAccount()));

        for (String[] route : new String[][] {{"5", "/admin-core-service/v1/learner/enroll", INVITE_FORM_REQUEST},
                {"6", "/admin-core-service/v2/learner/enroll", CART_REQUEST}}) {
            Object controller = "5".equals(route[0]) ? route5 : route6;

            String full = bodyOf(controller, route[1], route[2], "full");
            assertEquals(asBuilt, json(full), "route " + route[0]);
            assertTrue(full.contains("\"username\":\"asha.rao\""), full);
            assertTrue(full.contains("\"last_login_time\":1766400000000"), full);
            assertFalse(full.contains("login_code"), full);

            String minimal = bodyOf(controller, route[1], route[2], "minimal");
            ObjectNode expected = asBuilt.deepCopy();
            // The address is answered as the request wrote it.
            expected.set("user", minimalUser(ACCOUNT, "Asha.Rao@example.com", true));
            assertEquals(expected, json(minimal), "route " + route[0]);
            assertTrue(minimal.contains("\"username\":null"), minimal);
            assertTrue(minimal.contains("\"password\":null"), minimal);
            assertTrue(minimal.contains("\"roles\":[]"), minimal);
            assertTrue(minimal.contains("\"last_login_time\":null"), minimal);
            assertTrue(minimal.contains("\"email\":\"Asha.Rao@example.com\""), minimal);
            assertFalse(minimal.contains("login_code"), minimal);
            for (String stored : STORED_VALUES) {
                assertFalse(json(minimal).get("user").toString().contains(stored), stored);
            }
        }
    }

    @Test
    @DisplayName("route 6 refuses a manual enrolment with either value, and enrols nobody")
    void aManualEnrolmentIsRefusedWithEitherValue() {
        for (String value : List.of("full", "minimal")) {
            rule.enrolAnswerExistingAccount = value;
            MultiPackageLearnerEnrollRequestDTO request = request6(null);
            request.setUserId(ACCOUNT);
            request.setEnrollmentType("MANUAL");

            ForbiddenException refused = assertThrows(ForbiddenException.class,
                    () -> route6.enrollMultiPackage(request));
            assertEquals("Manual enrollment needs an admin login", refused.getMessage());
        }
        verifyNoInteractions(cartService);
    }

    // ---- the signed-in route that shares the service ------------------------------------------

    @Test
    @DisplayName("the admin enrol route, which shares the service, hands on the service's own answer with either value")
    void theSignedInAdminRouteHandsOnTheServicesOwnAnswer() {
        AdminMultiPackageLearnerEnrollController adminRoute = new AdminMultiPackageLearnerEnrollController();
        ReflectionTestUtils.setField(adminRoute, "multiPackageLearnerEnrollService", cartService);
        ReflectionTestUtils.setField(adminRoute, "instituteAccessValidator", mock(InstituteAccessValidator.class));
        ReflectionTestUtils.setField(adminRoute, "enrollInviteRepository", mock(EnrollInviteRepository.class));
        cartServiceAnswers(() -> paidEnrolment(storedAccount()), null);
        JsonNode asBuilt = tree(paidEnrolment(storedAccount()));
        CustomUserDetails admin = mock(CustomUserDetails.class);

        for (String value : List.of("full", "minimal")) {
            rule.enrolAnswerExistingAccount = value;
            MultiPackageLearnerEnrollRequestDTO request = request6(null);
            request.setUserId(ACCOUNT);
            request.setEnrollmentType("MANUAL");

            assertEquals(asBuilt, tree(adminRoute.enrollMultiPackage(admin, request).getBody()), "value: " + value);
        }
        // The open route, same service answer, same value: reduced. The admin route never is.
        assertEquals(minimalUser(ACCOUNT, null, true), answer6("minimal", typed(null, "919999999999", null)).get("user"));
        verify(cartService, times(2)).enrollMultiPackage(any(MultiPackageLearnerEnrollRequestDTO.class));
        verify(cartService, times(1)).enrollMultiPackage(any(), any());
        // Neither the admin route nor the enrol services read the value.
        for (Class<?> type : List.of(AdminMultiPackageLearnerEnrollController.class,
                LearnerEnrollRequestService.class, MultiPackageLearnerEnrollService.class)) {
            assertTrue(Arrays.stream(type.getDeclaredFields())
                    .noneMatch(field -> field.getType() == PublicEnrollAnswer.class), type.getSimpleName());
        }
    }
}
