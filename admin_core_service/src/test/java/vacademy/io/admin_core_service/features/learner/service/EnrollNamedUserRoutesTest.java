package vacademy.io.admin_core_service.features.learner.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.core.security.ValidatorSwitches;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.learner.controller.LearnerEnrollRequestController;
import vacademy.io.admin_core_service.features.learner.controller.v2.AdminMultiPackageLearnerEnrollController;
import vacademy.io.admin_core_service.features.learner.controller.v2.MultiPackageLearnerEnrollController;
import vacademy.io.admin_core_service.features.learner.dto.v2.MultiPackageLearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollResponseDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.ClientAuthenticationRepository;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.core.exception.GlobalExceptionHandler;
import vacademy.io.common.exceptions.ForbiddenException;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * {@code POST /v1/learner/enroll} and {@code POST /v2/learner/enroll} with the check of
 * {@link EnrollNamedUserGuard} in front of the enrol services, for each value of
 * security.enrol-named-user.mode. The enrol services are mocked; the check is the real one, with
 * the real staff rule and the real check of client credentials. A route "without the check" is the
 * controller built by hand with no check set: it looks at no request.
 */
class EnrollNamedUserRoutesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String ROUTE_5 = "/admin-core-service/v1/learner/enroll";
    private static final String ROUTE_6 = "/admin-core-service/v2/learner/enroll";
    private static final String INSTITUTE = "inst-1";
    private static final String OTHER_INSTITUTE = "inst-2";
    private static final String ACCOUNT = "user-1";
    private static final String NOT_CALLER = "ENROL_NAMED_USER_NOT_CALLER";
    private static final String REFUSAL =
            "Access denied: only the account itself or staff of the institute can enrol an account by its id";
    /** The two headers a call of one of our own services carries. */
    private static final Map<String, String> OWN_SERVICE = Map.of("clientName", "auth_service", "Signature", "signature-1");
    private static final Map<String, Object> INVITE_MUST_BE_OPEN =
            Map.of(LearnerEnrollRequestService.ENFORCE_INVITE_AVAILABILITY, true);

    /** Route 5 with the id of the account to enrol beside what the form holds. */
    private static final String NAMED_5 = "{\"user\":{\"id\":\"user-1\",\"email\":\"asha.rao@example.com\","
            + "\"full_name\":\"Asha Rao\",\"mobile_number\":\"919999999999\",\"username\":\"asha.rao\","
            + "\"roles\":[\"STUDENT\"],\"root_user\":false},\"institute_id\":\"inst-1\","
            + "\"learner_package_session_enroll\":{\"package_session_ids\":[\"ps-1\"],\"plan_id\":\"plan-1\","
            + "\"payment_option_id\":\"option-1\",\"enroll_invite_id\":\"invite-1\"}}";

    /** The same form without the id: the enrol service looks the account up by what was typed. */
    private static final String TYPED_5 = NAMED_5.replace("\"id\":\"user-1\",", "");

    /** Route 6 with a user id and no user. */
    private static final String NAMED_6 = "{\"userId\":\"user-1\",\"institute_id\":\"inst-1\","
            + "\"enrollment_type\":\"BUY\",\"learner_package_session_enrollments\":[{\"package_session_id\":\"ps-1\","
            + "\"plan_id\":\"plan-1\",\"payment_option_id\":\"option-1\",\"enroll_invite_id\":\"invite-1\","
            + "\"requested_quantity\":1}]}";

    /** Route 6 as the cart sends it: what was typed, no id. */
    private static final String TYPED_6 = "{\"user\":{\"email\":\"asha.rao@example.com\",\"full_name\":\"Asha Rao\","
            + "\"mobile_number\":\"919999999999\",\"roles\":[\"STUDENT\"]},\"institute_id\":\"inst-1\","
            + "\"enrollment_type\":\"BUY\",\"learner_package_session_enrollments\":[{\"package_session_id\":\"ps-1\","
            + "\"plan_id\":\"plan-1\",\"payment_option_id\":\"option-1\",\"enroll_invite_id\":\"invite-1\","
            + "\"requested_quantity\":1}]}";

    private LearnerEnrollRequestService enrolService;
    private MultiPackageLearnerEnrollService cartService;
    private AdditionalChargeValidator rentCheck;
    private EnrollInviteRepository invites;
    private OpenRouteGuard openRouteGuard;
    private LearnerEnrollRequestController route5;
    private MultiPackageLearnerEnrollController route6;
    private ListAppender<ILoggingEvent> logs;
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        enrolService = mock(LearnerEnrollRequestService.class);
        cartService = mock(MultiPackageLearnerEnrollService.class);
        rentCheck = mock(AdditionalChargeValidator.class);
        invites = mock(EnrollInviteRepository.class);
        when(invites.findInstituteIdById("invite-1")).thenReturn(Optional.of(INSTITUTE));
        ClientAuthenticationRepository clients = mock(ClientAuthenticationRepository.class);
        when(clients.findSecretKeys("auth_service")).thenReturn(List.of("signature-1"));
        ClientAuthenticationService credentials = new ClientAuthenticationService();
        ReflectionTestUtils.setField(credentials, "clientAuthenticationRepository", clients);
        openRouteGuard = new OpenRouteGuard("enforce");
        ReflectionTestUtils.setField(openRouteGuard, "clientAuthenticationService", credentials);
        when(enrolService.recordLearnerRequest(any(LearnerEnrollRequestDTO.class), anyMap()))
                .thenAnswer(call -> enrolled());
        when(enrolService.recordLearnerRequest(any(LearnerEnrollRequestDTO.class), anyMap(),
                any(EnrollAccountOrigin.class))).thenAnswer(call -> enrolled());
        when(cartService.enrollMultiPackage(any(MultiPackageLearnerEnrollRequestDTO.class)))
                .thenAnswer(call -> enrolled());

        route5 = new LearnerEnrollRequestController();
        ReflectionTestUtils.setField(route5, "learnerEnrollRequestService", enrolService);
        ReflectionTestUtils.setField(route5, "openLearnerEnrollService", mock(OpenLearnerEnrollService.class));
        ReflectionTestUtils.setField(route5, "additionalChargeValidator", rentCheck);
        ReflectionTestUtils.setField(route5, "publicEnrollRoleGuard", mock(PublicEnrollRoleGuard.class));

        route6 = new MultiPackageLearnerEnrollController();
        ReflectionTestUtils.setField(route6, "multiPackageLearnerEnrollService", cartService);
        ReflectionTestUtils.setField(route6, "publicEnrollRoleGuard", mock(PublicEnrollRoleGuard.class));

        Logger logger = (Logger) LoggerFactory.getLogger(EnrollNamedUserGuard.class);
        levelBefore = logger.getLevel();
        logger.setLevel(Level.TRACE);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        Logger logger = (Logger) LoggerFactory.getLogger(EnrollNamedUserGuard.class);
        logger.detachAppender(logs);
        logger.setLevel(levelBefore);
        SecurityContextHolder.clearContext();
    }

    /** What the enrol services answer: the account and its plan. */
    private static LearnerEnrollResponseDTO enrolled() {
        UserDTO user = new UserDTO();
        user.setId(ACCOUNT);
        user.setUsername("asha.rao");
        user.setEmail("asha.rao@example.com");
        user.setFullName("Asha Rao");
        user.setMobileNumber("919999999999");
        user.setRoles(new ArrayList<>(List.of("STUDENT")));
        LearnerEnrollResponseDTO answer = new LearnerEnrollResponseDTO();
        answer.setUser(user);
        answer.setUserPlanId("plan-1");
        return answer;
    }

    /** Both routes with the check on {@code mode}; null: both routes without the check. */
    private void check(String mode) {
        EnrollNamedUserGuard guard = mode == null ? null : new EnrollNamedUserGuard(openRouteGuard,
                ValidatorSwitches.off(new InstituteAccessValidator()), invites, mode);
        ReflectionTestUtils.setField(route5, "enrollNamedUserGuard", guard);
        ReflectionTestUtils.setField(route6, "enrollNamedUserGuard", guard);
    }

    /** Root flag set on every principal: learners and staff alike carry it, and it decides nothing here. */
    private static CustomUserDetails principal(String userId, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(true);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    /** A valid bearer token on the open route: the shared filter leaves the caller in the security context. */
    private static void signedIn(CustomUserDetails caller) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(caller, null, caller.getAuthorities()));
    }

    private static void noLogin() {
        SecurityContextHolder.clearContext();
    }

    private MvcResult send(String path, String body, String clientId) throws Exception {
        return sendWith(path, body, clientId != null ? Map.of("clientId", clientId) : Map.of());
    }

    private MvcResult sendWith(String path, String body, Map<String, String> headers) throws Exception {
        Object controller = ROUTE_5.equals(path) ? route5 : route6;
        MockHttpServletRequestBuilder request = post(path).contentType(MediaType.APPLICATION_JSON).content(body);
        for (Map.Entry<String, String> header : headers.entrySet()) {
            request = request.header(header.getKey(), header.getValue());
        }
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build()
                .perform(request).andReturn();
    }

    private static int status(MvcResult result) {
        return result.getResponse().getStatus();
    }

    private static String body(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString();
    }

    /** Every header of an answer with its values, in the order they were set. */
    private static List<String> headers(MvcResult result) {
        List<String> headers = new ArrayList<>();
        for (String name : result.getResponse().getHeaderNames()) {
            headers.add(name + "=" + result.getResponse().getHeaders(name));
        }
        return headers;
    }

    private List<String> written() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static String line(String route, boolean signedIn, String mode) {
        return NOT_CALLER + " route=" + route + " signed_in=" + signedIn + " institute=" + INSTITUTE + " mode=" + mode;
    }

    // ---- off and log -------------------------------------------------------------------------

    @Test
    @DisplayName("off and log: a request that names an account, sent with no login, is answered and enrolled as without the check")
    void offAndLogAnswerAsWithoutTheCheck() throws Exception {
        noLogin();
        for (String[] route : new String[][] {{ROUTE_5, NAMED_5, "v1"}, {ROUTE_6, NAMED_6, "v2"}}) {
            check(null);
            MvcResult unchecked = send(route[0], route[1], null);
            assertEquals(200, status(unchecked));
            assertEquals(JSON.valueToTree(enrolled()), JSON.readTree(body(unchecked)));
            assertEquals(List.of(), written());

            check("off");
            MvcResult off = send(route[0], route[1], null);
            assertEquals(200, status(off));
            assertEquals(body(unchecked), body(off));
            assertEquals(headers(unchecked), headers(off));
            assertEquals(List.of(), written());

            check("log");
            MvcResult log = send(route[0], route[1], null);
            assertEquals(200, status(log));
            assertEquals(body(unchecked), body(log));
            assertEquals(headers(unchecked), headers(log));
            assertEquals(List.of(line(route[2], false, "log")), written());
            assertEquals(Level.WARN, logs.list.get(0).getLevel());
            logs.list.clear();
        }
        // The enrol services got the same request each time, and route 5's own checks ran each time.
        ArgumentCaptor<LearnerEnrollRequestDTO> to5 = ArgumentCaptor.forClass(LearnerEnrollRequestDTO.class);
        verify(enrolService, times(3)).recordLearnerRequest(to5.capture(), eq(INVITE_MUST_BE_OPEN));
        ArgumentCaptor<MultiPackageLearnerEnrollRequestDTO> to6 =
                ArgumentCaptor.forClass(MultiPackageLearnerEnrollRequestDTO.class);
        verify(cartService, times(3)).enrollMultiPackage(to6.capture());
        for (int call = 1; call < 3; call++) {
            assertEquals(JSON.valueToTree(to5.getAllValues().get(0)), JSON.valueToTree(to5.getAllValues().get(call)));
            assertEquals(JSON.valueToTree(to6.getAllValues().get(0)), JSON.valueToTree(to6.getAllValues().get(call)));
        }
        assertEquals(ACCOUNT, to5.getAllValues().get(2).getUser().getId());
        assertEquals(ACCOUNT, to6.getAllValues().get(2).getUserId());
        verify(enrolService, times(3)).isClientPaymentConfirmation(any());
        verify(rentCheck, times(3)).validateLegacyRentRequest(any());
        verifyNoMoreInteractions(enrolService, cartService);
    }

    // ---- enforce -----------------------------------------------------------------------------

    @Test
    @DisplayName("enforce: the same request with no login is answered 403 with a plain sentence, and nothing reaches the enrol services")
    void enforceRefusesBeforeAnythingIsStored() throws Exception {
        noLogin();
        check("enforce");
        for (String[] route : new String[][] {{ROUTE_5, NAMED_5, "v1"}, {ROUTE_6, NAMED_6, "v2"}}) {
            logs.list.clear();
            MvcResult refused = send(route[0], route[1], null);
            assertEquals(403, status(refused));
            JsonNode answer = JSON.readTree(body(refused));
            assertEquals(REFUSAL, answer.get("ex").asText());
            assertEquals("403 FORBIDDEN", answer.get("responseCode").asText());
            assertEquals(List.of(line(route[2], false, "enforce")), written());
        }
        verify(enrolService, times(1)).isClientPaymentConfirmation(any());
        verifyNoMoreInteractions(enrolService);
        verifyNoInteractions(cartService, rentCheck);

        // The exception is the one the route's own refusals use.
        LearnerEnrollRequestDTO named5 = JSON.readValue(NAMED_5, LearnerEnrollRequestDTO.class);
        assertEquals(REFUSAL, assertThrows(ForbiddenException.class, () -> route5.enrollLearner(named5)).getMessage());
        MultiPackageLearnerEnrollRequestDTO named6 = JSON.readValue(NAMED_6, MultiPackageLearnerEnrollRequestDTO.class);
        assertEquals(REFUSAL, assertThrows(ForbiddenException.class, () -> route6.enrollMultiPackage(named6)).getMessage());
        verify(enrolService, never()).recordLearnerRequest(any(), anyMap());
        verifyNoInteractions(cartService, rentCheck);
    }

    @Test
    @DisplayName("enforce: the account itself and staff of the institute enrol as without the check; other callers get 403")
    void enforceLetsTheAccountAndStaffThrough() throws Exception {
        for (String[] route : new String[][] {{ROUTE_5, NAMED_5, "v1"}, {ROUTE_6, NAMED_6, "v2"}}) {
            noLogin();
            check(null);
            String unchecked = body(send(route[0], route[1], null));

            check("enforce");
            logs.list.clear();
            // The learner app, signed in, enrolling its own account; it sends no clientId here.
            signedIn(principal(ACCOUNT, "STUDENT"));
            MvcResult own = send(route[0], route[1], null);
            assertEquals(200, status(own));
            assertEquals(unchecked, body(own));
            // An admin of the institute the enrol link belongs to.
            signedIn(principal("admin-1", "ADMIN"));
            MvcResult staff = send(route[0], route[1], INSTITUTE);
            assertEquals(200, status(staff));
            assertEquals(unchecked, body(staff));
            assertEquals(List.of(), written());

            // The same admin signed in to another institute, and another learner.
            MvcResult elsewhere = send(route[0], route[1], OTHER_INSTITUTE);
            assertEquals(403, status(elsewhere));
            signedIn(principal("user-2", "STUDENT"));
            MvcResult other = send(route[0], route[1], INSTITUTE);
            assertEquals(403, status(other));
            assertEquals(REFUSAL, JSON.readTree(body(other)).get("ex").asText());
            assertEquals(List.of(line(route[2], true, "enforce"), line(route[2], true, "enforce")), written());
        }
        // Each route enrolled three times: without the check, for the account and for the admin.
        verify(enrolService, times(3)).recordLearnerRequest(any(LearnerEnrollRequestDTO.class), eq(INVITE_MUST_BE_OPEN));
        verify(cartService, times(3)).enrollMultiPackage(any(MultiPackageLearnerEnrollRequestDTO.class));
    }

    // ---- calls of our own services, and lookups that fail -------------------------------------

    @Test
    @DisplayName("a call of an own service, with valid client credentials, is enrolled as without the check with every value, and nothing is written")
    void aCallOfAnOwnServiceIsEnrolled() throws Exception {
        noLogin();
        for (String[] route : new String[][] {{ROUTE_5, NAMED_5, "v1"}, {ROUTE_6, NAMED_6, "v2"}}) {
            check(null);
            MvcResult unchecked = sendWith(route[0], route[1], OWN_SERVICE);
            for (String mode : List.of("off", "log", "enforce")) {
                check(mode);
                MvcResult now = sendWith(route[0], route[1], OWN_SERVICE);
                assertEquals(200, status(now), mode);
                assertEquals(body(unchecked), body(now), mode);
                assertEquals(headers(unchecked), headers(now), mode);
            }
        }
        assertEquals(List.of(), written());
        verifyNoInteractions(invites);
        verify(enrolService, times(4)).recordLearnerRequest(any(LearnerEnrollRequestDTO.class), eq(INVITE_MUST_BE_OPEN));
        verify(cartService, times(4)).enrollMultiPackage(any(MultiPackageLearnerEnrollRequestDTO.class));

        // The same requests with a signature that is not the service's, or with its name alone.
        for (Map<String, String> notValid : List.of(Map.of("clientName", "auth_service", "Signature", "signature-2"),
                Map.of("clientName", "auth_service"))) {
            for (String[] route : new String[][] {{ROUTE_5, NAMED_5, "v1"}, {ROUTE_6, NAMED_6, "v2"}}) {
                logs.list.clear();
                check("log");
                assertEquals(200, status(sendWith(route[0], route[1], notValid)));
                check("enforce");
                MvcResult refused = sendWith(route[0], route[1], notValid);
                assertEquals(403, status(refused));
                assertEquals(REFUSAL, JSON.readTree(body(refused)).get("ex").asText());
                assertEquals(List.of(line(route[2], false, "log"), line(route[2], false, "enforce")), written());
            }
        }
        verify(enrolService, times(6)).recordLearnerRequest(any(LearnerEnrollRequestDTO.class), eq(INVITE_MUST_BE_OPEN));
        verify(cartService, times(6)).enrollMultiPackage(any(MultiPackageLearnerEnrollRequestDTO.class));
    }

    @Test
    @DisplayName("the enrol link cannot be read: log enrols as without the check, enforce answers 503 with a plain sentence and nothing reaches the enrol services")
    void aLookupThatFails() throws Exception {
        when(invites.findInstituteIdById("invite-1")).thenThrow(new IllegalStateException("link of user-1"));
        for (CustomUserDetails caller : Arrays.asList(null, principal("admin-1", "ADMIN"))) {
            noLogin();
            if (caller != null) {
                signedIn(caller);
            }
            for (String[] route : new String[][] {{ROUTE_5, NAMED_5, "v1"}, {ROUTE_6, NAMED_6, "v2"}}) {
                String line = "ENROL_NAMED_USER_LOOKUP_FAILED route=" + route[2] + " error=IllegalStateException mode=";
                check(null);
                MvcResult unchecked = send(route[0], route[1], INSTITUTE);
                logs.list.clear();

                check("log");
                MvcResult log = send(route[0], route[1], INSTITUTE);
                assertEquals(200, status(log));
                assertEquals(body(unchecked), body(log));
                assertEquals(headers(unchecked), headers(log));
                assertEquals(List.of(line + "log"), written());

                logs.list.clear();
                check("enforce");
                MvcResult notChecked = send(route[0], route[1], INSTITUTE);
                assertEquals(503, status(notChecked));
                JsonNode answer = JSON.readTree(body(notChecked));
                assertEquals("Your access could not be checked just now. Please try again.", answer.get("ex").asText());
                assertEquals("503 SERVICE_UNAVAILABLE", answer.get("responseCode").asText());
                assertEquals(List.of(line + "enforce"), written());
            }
        }
        // For each caller: once without the check and once with log.
        verify(enrolService, times(4)).recordLearnerRequest(any(LearnerEnrollRequestDTO.class), eq(INVITE_MUST_BE_OPEN));
        verify(cartService, times(4)).enrollMultiPackage(any(MultiPackageLearnerEnrollRequestDTO.class));
    }

    // ---- requests the check does not look at ------------------------------------------------

    @Test
    @DisplayName("a request that names no account by its id is enrolled as without the check with every value, and nothing is written")
    void aRequestWithoutAnIdIsNotLookedAt() throws Exception {
        noLogin();
        for (String[] route : new String[][] {{ROUTE_5, TYPED_5}, {ROUTE_6, TYPED_6}}) {
            check(null);
            String unchecked = body(send(route[0], route[1], null));
            for (String mode : List.of("off", "log", "enforce")) {
                check(mode);
                MvcResult now = send(route[0], route[1], null);
                assertEquals(200, status(now), mode);
                assertEquals(unchecked, body(now), mode);
            }
        }
        assertEquals(List.of(), written());
        verify(enrolService, times(4)).recordLearnerRequest(any(LearnerEnrollRequestDTO.class), eq(INVITE_MUST_BE_OPEN));
        verify(cartService, times(4)).enrollMultiPackage(any(MultiPackageLearnerEnrollRequestDTO.class));
        verifyNoInteractions(invites);

        // The same forms with the id in them are refused in enforce.
        assertEquals(403, status(send(ROUTE_5, NAMED_5, null)));
        assertEquals(403, status(send(ROUTE_6, NAMED_6, null)));
    }

    @Test
    @DisplayName("route 5: a gateway's payment confirmation is not looked at; the same request as a new enrolment is")
    void aPaymentConfirmationIsNotLookedAt() throws Exception {
        noLogin();
        when(enrolService.isClientPaymentConfirmation(any())).thenReturn(true);
        check(null);
        String unchecked = body(send(ROUTE_5, NAMED_5, null));
        for (String mode : List.of("off", "log", "enforce")) {
            check(mode);
            MvcResult confirmed = send(ROUTE_5, NAMED_5, null);
            assertEquals(200, status(confirmed), mode);
            assertEquals(unchecked, body(confirmed), mode);
        }
        assertEquals(List.of(), written());
        verify(enrolService, times(4)).recordLearnerRequest(any(LearnerEnrollRequestDTO.class), eq(INVITE_MUST_BE_OPEN));
        // A confirmation skips the rent check too.
        verifyNoInteractions(rentCheck);

        when(enrolService.isClientPaymentConfirmation(any())).thenReturn(false);
        assertEquals(403, status(send(ROUTE_5, NAMED_5, null)));
        assertEquals(List.of(line("v1", false, "enforce")), written());
        verify(enrolService, times(4)).recordLearnerRequest(any(LearnerEnrollRequestDTO.class), anyMap());
    }

    @Test
    @DisplayName("route 6: a manual enrolment keeps its own refusal with every value, and nothing is written")
    void aManualEnrolmentKeepsItsOwnRefusal() throws Exception {
        noLogin();
        String manual = NAMED_6.replace("\"BUY\"", "\"MANUAL\"");
        for (String mode : Arrays.asList(null, "off", "log", "enforce")) {
            check(mode);
            MvcResult refused = send(ROUTE_6, manual, null);
            assertEquals(403, status(refused), String.valueOf(mode));
            assertEquals("Manual enrollment needs an admin login", JSON.readTree(body(refused)).get("ex").asText());
        }
        assertEquals(List.of(), written());
        verifyNoInteractions(cartService, invites);
    }

    // ---- with the answer switch, and the routes that share the services ------------------------

    @Test
    @DisplayName("the check comes before the answer switch: a refused request gets no answer about the account, an accepted one the answer of that switch")
    void withTheAnswerSwitch() throws Exception {
        PublicEnrollAnswer answerRule = new PublicEnrollAnswer();
        answerRule.enrolAnswerExistingAccount = "minimal";
        ReflectionTestUtils.setField(route5, "publicEnrollAnswer", answerRule);
        check("enforce");

        noLogin();
        MvcResult refused = send(ROUTE_5, NAMED_5, null);
        assertEquals(403, status(refused));
        assertTrue(JSON.readTree(body(refused)).path("user").isMissingNode());

        signedIn(principal(ACCOUNT, "STUDENT"));
        MvcResult own = send(ROUTE_5, NAMED_5, null);
        assertEquals(200, status(own));
        JsonNode user = JSON.readTree(body(own)).get("user");
        assertEquals(ACCOUNT, user.get("id").asText());
        assertTrue(user.get("username").isNull());
        assertEquals("asha.rao@example.com", user.get("email").asText());

        answerRule.enrolAnswerExistingAccount = "full";
        assertEquals(JSON.valueToTree(enrolled()), JSON.readTree(body(send(ROUTE_5, NAMED_5, null))));
    }

    @Test
    @DisplayName("only the two routes without a login hold the check: the admin enrol route and the enrol services do not")
    void onlyTheOpenRoutesHoldTheCheck() {
        for (Class<?> type : List.of(LearnerEnrollRequestController.class, MultiPackageLearnerEnrollController.class)) {
            List<Field> held = Arrays.stream(type.getDeclaredFields())
                    .filter(field -> field.getType() == EnrollNamedUserGuard.class).toList();
            assertEquals(1, held.size(), type.getSimpleName());
            assertTrue(held.get(0).isAnnotationPresent(Autowired.class), type.getSimpleName());
        }
        for (Class<?> type : List.of(AdminMultiPackageLearnerEnrollController.class,
                LearnerEnrollRequestService.class, MultiPackageLearnerEnrollService.class)) {
            assertTrue(Arrays.stream(type.getDeclaredFields())
                    .noneMatch(field -> field.getType() == EnrollNamedUserGuard.class), type.getSimpleName());
        }
    }
}
