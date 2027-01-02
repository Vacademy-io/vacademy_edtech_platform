package vacademy.io.admin_core_service.features.learner.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import jakarta.annotation.PostConstruct;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import vacademy.io.admin_core_service.core.security.InstituteAccessValidator;
import vacademy.io.admin_core_service.core.security.OpenRouteGuard;
import vacademy.io.admin_core_service.core.security.ValidatorSwitches;
import vacademy.io.admin_core_service.features.enroll_invite.repository.EnrollInviteRepository;
import vacademy.io.admin_core_service.features.learner.dto.v2.LearnerPackageSessionEnrollmentItemDTO;
import vacademy.io.admin_core_service.features.learner.dto.v2.MultiPackageLearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.UserDTO;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.dto.learner.LearnerEnrollRequestDTO;
import vacademy.io.common.auth.dto.learner.LearnerPackageSessionsEnrollDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.repository.ClientAuthenticationRepository;
import vacademy.io.common.auth.service.ClientAuthenticationService;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.ForbiddenException;
import vacademy.io.common.exceptions.VacademyException;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * An enrol request without a login that names the account to enrol by its id: who may send it,
 * with each value of security.enrol-named-user.mode. The real {@link InstituteAccessValidator}
 * decides who is staff, with the clientId header set; the real {@link OpenRouteGuard} reads the
 * signed-in caller from the security context and checks the client credentials of a service call.
 * The two reads behind it are mocked: the institute of an enrol link and the secret of a client.
 */
class EnrollNamedUserGuardTest {

    private static final String INSTITUTE = "inst-1";
    private static final String OTHER_INSTITUTE = "inst-2";
    private static final String INVITE = "invite-1";
    private static final String OTHER_INVITE = "invite-2";
    private static final String ACCOUNT = "user-1";
    private static final String SERVICE = "auth_service";
    private static final String SIGNATURE = "signature-1";
    private static final String NOT_CALLER = "ENROL_NAMED_USER_NOT_CALLER";
    private static final String LOOKUP_FAILED = "ENROL_NAMED_USER_LOOKUP_FAILED";
    private static final String REFUSAL =
            "Access denied: only the account itself or staff of the institute can enrol an account by its id";
    private static final String NOT_CHECKED = "Your access could not be checked just now. Please try again.";

    private final EnrollInviteRepository invites = mock(EnrollInviteRepository.class);
    private final ClientAuthenticationRepository clients = mock(ClientAuthenticationRepository.class);
    private final InstituteAccessValidator validator = ValidatorSwitches.off(new InstituteAccessValidator());
    private final OpenRouteGuard openRouteGuard = new OpenRouteGuard("enforce");
    private ListAppender<ILoggingEvent> logs;
    private Level levelBefore;

    @BeforeEach
    void setUp() {
        invite(INVITE, INSTITUTE);
        invite(OTHER_INVITE, OTHER_INSTITUTE);
        when(clients.findSecretKeys(SERVICE)).thenReturn(List.of(SIGNATURE));
        ClientAuthenticationService credentials = new ClientAuthenticationService();
        ReflectionTestUtils.setField(credentials, "clientAuthenticationRepository", clients);
        ReflectionTestUtils.setField(openRouteGuard, "clientAuthenticationService", credentials);
        clientId(INSTITUTE);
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
        RequestContextHolder.resetRequestAttributes();
    }

    private EnrollNamedUserGuard guard(String mode) {
        return new EnrollNamedUserGuard(openRouteGuard, validator, invites, mode);
    }

    /** An enrol link; one without an institute answers the lookup like one that does not exist. */
    private void invite(String id, String instituteId) {
        when(invites.findInstituteIdById(id)).thenReturn(Optional.ofNullable(instituteId));
    }

    private static void clientId(String id) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (id != null) {
            request.addHeader("clientId", id);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    /** A call as one of our own services sends it: its name and its signature, no clientId (null: no such header). */
    private static void serviceCall(String clientName, String... signatures) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (clientName != null) {
            request.addHeader("clientName", clientName);
        }
        for (String signature : signatures) {
            request.addHeader("Signature", signature);
        }
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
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

    /** Puts {@code userId} on the platform allowlist for the duration of the returned scope. */
    private static MockedStatic<SuperAdminAuthUtil> allowlist(String userId) {
        MockedStatic<SuperAdminAuthUtil> util = mockStatic(SuperAdminAuthUtil.class);
        util.when(() -> SuperAdminAuthUtil.isSuperAdminUserId(anyString()))
                .thenAnswer(inv -> userId.equals(inv.getArgument(0)));
        util.when(() -> SuperAdminAuthUtil.requireSuperAdmin(any())).thenAnswer(inv -> {
            CustomUserDetails user = inv.getArgument(0);
            if (user == null || !userId.equals(user.getUserId())) {
                throw new VacademyException("Super admin access required");
            }
            return null;
        });
        return util;
    }

    // ---- the requests ------------------------------------------------------------------------

    /** What a person typed, plus the id of the account to enrol (null: no account is named). */
    private static UserDTO user(String id) {
        UserDTO user = new UserDTO();
        user.setId(id);
        user.setEmail("asha.rao@example.com");
        user.setMobileNumber("919999999999");
        user.setUsername("asha.rao");
        user.setFullName("Asha Rao");
        return user;
    }

    /** Route 5: one enrol link. */
    private static LearnerEnrollRequestDTO v1(UserDTO user, String instituteId, String inviteId) {
        LearnerPackageSessionsEnrollDTO enrol = new LearnerPackageSessionsEnrollDTO();
        enrol.setEnrollInviteId(inviteId);
        enrol.setPackageSessionIds(List.of("ps-1"));
        LearnerEnrollRequestDTO request = new LearnerEnrollRequestDTO();
        request.setUser(user);
        request.setInstituteId(instituteId);
        request.setLearnerPackageSessionEnroll(enrol);
        return request;
    }

    /** Route 6: one line for each enrol link (a null link is a line without one). */
    private static MultiPackageLearnerEnrollRequestDTO v2(UserDTO user, String userId, String instituteId,
            String... inviteIds) {
        List<LearnerPackageSessionEnrollmentItemDTO> lines = new ArrayList<>();
        for (String inviteId : inviteIds) {
            LearnerPackageSessionEnrollmentItemDTO line = new LearnerPackageSessionEnrollmentItemDTO();
            line.setPackageSessionId("ps-" + (lines.size() + 1));
            line.setEnrollInviteId(inviteId);
            lines.add(line);
        }
        MultiPackageLearnerEnrollRequestDTO request = new MultiPackageLearnerEnrollRequestDTO();
        request.setUser(user);
        request.setUserId(userId);
        request.setInstituteId(instituteId);
        request.setLearnerPackageSessionEnrollments(lines);
        return request;
    }

    /** The three ways a request names an account by its id, each for the same account, institute and link. */
    private static List<Consumer<EnrollNamedUserGuard>> namedRequests(String instituteId, String inviteId) {
        return List.of(
                guard -> guard.checkV1(v1(user(ACCOUNT), instituteId, inviteId)),
                guard -> guard.checkV2(v2(user(ACCOUNT), null, instituteId, inviteId)),
                guard -> guard.checkV2(v2(null, ACCOUNT, instituteId, inviteId)));
    }

    private static final List<String> ROUTES = List.of("v1", "v2", "v2");

    private List<String> written() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    /** Every value of the switch: the request goes on and nothing is written. */
    private void assertGoesOnUnremarked(Consumer<EnrollNamedUserGuard> request) {
        for (String mode : List.of("off", "log", "enforce")) {
            logs.list.clear();
            assertDoesNotThrow(() -> request.accept(guard(mode)), mode);
            assertEquals(List.of(), written(), mode);
        }
    }

    /**
     * off: the request goes on, nothing written. log: it goes on and one WARN line is written.
     * enforce: 403 and the same line with mode=enforce.
     */
    private void assertOutsideTheRule(Consumer<EnrollNamedUserGuard> request, String route, boolean signedIn,
            String institute) {
        String line = NOT_CALLER + " route=" + route + " signed_in=" + signedIn + " institute=" + institute;
        logs.list.clear();
        assertDoesNotThrow(() -> request.accept(guard("off")));
        assertEquals(List.of(), written());

        assertDoesNotThrow(() -> request.accept(guard("log")));
        assertEquals(List.of(line + " mode=log"), written());
        assertEquals(Level.WARN, logs.list.get(0).getLevel());

        logs.list.clear();
        ForbiddenException refused = assertThrows(ForbiddenException.class, () -> request.accept(guard("enforce")));
        assertEquals(REFUSAL, refused.getMessage());
        assertEquals(List.of(line + " mode=enforce"), written());
        assertEquals(Level.WARN, logs.list.get(0).getLevel());
    }

    /**
     * off: the request goes on, nothing written. log: it goes on and one WARN line names the
     * failure. enforce: 503 and the same line with mode=enforce. The line about a caller outside
     * the rule is written in none of them.
     */
    private void assertNotChecked(Function<String, EnrollNamedUserGuard> guards,
            Consumer<EnrollNamedUserGuard> request, String route, String error) {
        String line = LOOKUP_FAILED + " route=" + route + " error=" + error;
        logs.list.clear();
        assertDoesNotThrow(() -> request.accept(guards.apply("off")));
        assertEquals(List.of(), written());

        assertDoesNotThrow(() -> request.accept(guards.apply("log")));
        assertEquals(List.of(line + " mode=log"), written());
        assertEquals(Level.WARN, logs.list.get(0).getLevel());

        logs.list.clear();
        VacademyException refused = assertThrows(VacademyException.class, () -> request.accept(guards.apply("enforce")));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, refused.getStatus());
        assertEquals(NOT_CHECKED, refused.getMessage());
        assertEquals(List.of(line + " mode=enforce"), written());
        assertEquals(Level.WARN, logs.list.get(0).getLevel());
    }

    // ---- who may name an account by its id -------------------------------------------------

    @Test
    @DisplayName("no login: a request that names an account by its id is outside the rule, on both routes")
    void noLoginNamingAnAccount() {
        noLogin();
        List<Consumer<EnrollNamedUserGuard>> requests = namedRequests(INSTITUTE, INVITE);
        for (int i = 0; i < requests.size(); i++) {
            assertOutsideTheRule(requests.get(i), ROUTES.get(i), false, INSTITUTE);
        }
        // A token that did not authenticate is no login.
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal(ACCOUNT, "STUDENT"), null));
        assertOutsideTheRule(requests.get(0), "v1", false, INSTITUTE);
    }

    @Test
    @DisplayName("a request that names no account by its id is not looked at, whoever sends it")
    void aRequestThatNamesNoAccount() {
        OpenRouteGuard callerReader = mock(OpenRouteGuard.class);
        InstituteAccessValidator staffRule = mock(InstituteAccessValidator.class);
        List<Consumer<EnrollNamedUserGuard>> requests = List.of(
                guard -> guard.checkV1(v1(user(null), INSTITUTE, INVITE)),
                guard -> guard.checkV1(v1(user(""), INSTITUTE, INVITE)),
                guard -> guard.checkV1(v1(user("  "), INSTITUTE, INVITE)),
                guard -> guard.checkV1(v1(null, INSTITUTE, INVITE)),
                guard -> guard.checkV2(v2(user(null), null, INSTITUTE, INVITE)),
                guard -> guard.checkV2(v2(null, null, INSTITUTE, INVITE)),
                guard -> guard.checkV2(v2(null, " ", INSTITUTE, INVITE)),
                // The enrol service reads userId only when there is no user: this one names nobody.
                guard -> guard.checkV2(v2(user(null), ACCOUNT, INSTITUTE, INVITE)),
                guard -> guard.checkV1(null),
                guard -> guard.checkV2(null));
        for (Consumer<EnrollNamedUserGuard> request : requests) {
            for (String mode : List.of("off", "log", "enforce")) {
                assertDoesNotThrow(() -> request.accept(
                        new EnrollNamedUserGuard(callerReader, staffRule, invites, mode)), mode);
            }
        }
        assertEquals(List.of(), written());
        verifyNoInteractions(callerReader, staffRule, invites);

        // The same requests with the id in them are looked at.
        noLogin();
        assertOutsideTheRule(guard -> guard.checkV1(v1(user(ACCOUNT), INSTITUTE, INVITE)), "v1", false, INSTITUTE);
    }

    @Test
    @DisplayName("the account itself, signed in, may name its own id; no clientId and no link lookup is needed")
    void theAccountItself() {
        signedIn(principal(ACCOUNT, "STUDENT"));
        for (Consumer<EnrollNamedUserGuard> request : namedRequests(INSTITUTE, INVITE)) {
            assertGoesOnUnremarked(request);
        }
        // An app that sends no clientId: the sign-in carries no roles at all.
        clientId(null);
        signedIn(principal(ACCOUNT));
        for (Consumer<EnrollNamedUserGuard> request : namedRequests(INSTITUTE, INVITE)) {
            assertGoesOnUnremarked(request);
        }
        // Signed in to another institute, enrolling in this one.
        clientId(OTHER_INSTITUTE);
        signedIn(principal(ACCOUNT, "STUDENT"));
        for (Consumer<EnrollNamedUserGuard> request : namedRequests(INSTITUTE, INVITE)) {
            assertGoesOnUnremarked(request);
        }
        verifyNoInteractions(invites);
    }

    @Test
    @DisplayName("another signed-in learner is outside the rule, of the same institute or not")
    void anotherLearner() {
        signedIn(principal("user-2", "STUDENT"));
        List<Consumer<EnrollNamedUserGuard>> requests = namedRequests(INSTITUTE, INVITE);
        for (int i = 0; i < requests.size(); i++) {
            assertOutsideTheRule(requests.get(i), ROUTES.get(i), true, INSTITUTE);
        }
        // A learner who also holds TEACHER from self-signup is still a learner.
        signedIn(principal("user-3", "STUDENT", "TEACHER"));
        assertOutsideTheRule(requests.get(0), "v1", true, INSTITUTE);
        // An id that only starts like the caller's, or differs in letter case, is another account.
        signedIn(principal("user-10", "STUDENT"));
        assertOutsideTheRule(requests.get(0), "v1", true, INSTITUTE);
        signedIn(principal("USER-1", "STUDENT"));
        assertOutsideTheRule(requests.get(0), "v1", true, INSTITUTE);
        // No clientId: no roles.
        clientId(null);
        signedIn(principal("user-2"));
        assertOutsideTheRule(requests.get(2), "v2", true, INSTITUTE);
    }

    @Test
    @DisplayName("admin, teacher and custom staff roles of the institute the enrolment is for may name an account")
    void staffOfTheInstitute() {
        for (CustomUserDetails staff : List.of(principal("admin-1", "ADMIN"), principal("teacher-1", "TEACHER"),
                principal("counsellor-1", "COUNSELLOR", "SOME_PERMISSION"))) {
            signedIn(staff);
            for (Consumer<EnrollNamedUserGuard> request : namedRequests(INSTITUTE, INVITE)) {
                assertGoesOnUnremarked(request);
            }
        }
    }

    @Test
    @DisplayName("staff of another institute are outside the rule")
    void staffOfAnotherInstitute() {
        // Signed in to institute 2; the enrolment is for institute 1.
        clientId(OTHER_INSTITUTE);
        signedIn(principal("admin-2", "ADMIN"));
        List<Consumer<EnrollNamedUserGuard>> requests = namedRequests(INSTITUTE, INVITE);
        for (int i = 0; i < requests.size(); i++) {
            assertOutsideTheRule(requests.get(i), ROUTES.get(i), true, INSTITUTE);
        }
        // Naming institute 1 as clientId gives no role there: the sign-in carries none.
        clientId(INSTITUTE);
        signedIn(principal("admin-2"));
        assertOutsideTheRule(requests.get(0), "v1", true, INSTITUTE);
        // No clientId at all.
        clientId(null);
        assertOutsideTheRule(requests.get(0), "v1", true, INSTITUTE);
    }

    @Test
    @DisplayName("the institute is the enrol link's, whatever institute the request names")
    void theInstituteIsTheEnrolLinks() {
        // Staff of institute 1. The request says institute 1, its link belongs to institute 2.
        signedIn(principal("admin-1", "ADMIN"));
        List<Consumer<EnrollNamedUserGuard>> foreignLink = namedRequests(INSTITUTE, OTHER_INVITE);
        for (int i = 0; i < foreignLink.size(); i++) {
            assertOutsideTheRule(foreignLink.get(i), ROUTES.get(i), true, OTHER_INSTITUTE);
        }
        // The request says institute 2, its link belongs to institute 1: staff of institute 1 may.
        for (Consumer<EnrollNamedUserGuard> request : namedRequests(OTHER_INSTITUTE, INVITE)) {
            assertGoesOnUnremarked(request);
        }
        // The same without a login: the line names the link's institute.
        noLogin();
        assertOutsideTheRule(namedRequests(OTHER_INSTITUTE, INVITE).get(0), "v1", false, INSTITUTE);
    }

    @Test
    @DisplayName("a link without an institute, an unknown link or no link: the institute is the request's")
    void theInstituteIsTheRequestsWithoutALink() {
        invite("invite-bare", null);
        invite("invite-blank", " ");
        when(invites.findInstituteIdById("invite-gone")).thenReturn(Optional.empty());
        for (String inviteId : Arrays.asList("invite-bare", "invite-blank", "invite-gone", null, "", " ")) {
            signedIn(principal("admin-1", "ADMIN"));
            for (Consumer<EnrollNamedUserGuard> request : namedRequests(INSTITUTE, inviteId)) {
                assertGoesOnUnremarked(request);
            }
            List<Consumer<EnrollNamedUserGuard>> elsewhere = namedRequests(OTHER_INSTITUTE, inviteId);
            for (int i = 0; i < elsewhere.size(); i++) {
                assertOutsideTheRule(elsewhere.get(i), ROUTES.get(i), true, OTHER_INSTITUTE);
            }
            noLogin();
            assertOutsideTheRule(namedRequests(INSTITUTE, inviteId).get(0), "v1", false, INSTITUTE);
        }
        // No institute anywhere: nobody is staff of it.
        signedIn(principal("admin-1", "ADMIN"));
        List<Consumer<EnrollNamedUserGuard>> nowhere = namedRequests(null, null);
        for (int i = 0; i < nowhere.size(); i++) {
            assertOutsideTheRule(nowhere.get(i), ROUTES.get(i), true, "-");
        }
        // A request without the enrol part, or an order without lines.
        LearnerEnrollRequestDTO bare = v1(user(ACCOUNT), INSTITUTE, INVITE);
        bare.setLearnerPackageSessionEnroll(null);
        assertGoesOnUnremarked(guard -> guard.checkV1(bare));
        MultiPackageLearnerEnrollRequestDTO noLines = v2(null, ACCOUNT, INSTITUTE);
        assertGoesOnUnremarked(guard -> guard.checkV2(noLines));
        noLines.setLearnerPackageSessionEnrollments(null);
        assertGoesOnUnremarked(guard -> guard.checkV2(noLines));
        noLogin();
        assertOutsideTheRule(guard -> guard.checkV1(bare), "v1", false, INSTITUTE);
        assertOutsideTheRule(guard -> guard.checkV2(noLines), "v2", false, INSTITUTE);
    }

    @Test
    @DisplayName("an order needs staff of the institute of every line")
    void anOrderOfSeveralLines() {
        signedIn(principal("admin-1", "ADMIN"));
        // Two links of institute 1, and a line without a link in a request of institute 1.
        invite("invite-3", INSTITUTE);
        assertGoesOnUnremarked(guard -> guard.checkV2(v2(null, ACCOUNT, INSTITUTE, INVITE, "invite-3", null)));
        assertGoesOnUnremarked(guard -> guard.checkV2(v2(user(ACCOUNT), null, INSTITUTE, INVITE, "invite-3")));
        // The second line's link belongs to institute 2: the line names that institute.
        assertOutsideTheRule(guard -> guard.checkV2(v2(null, ACCOUNT, INSTITUTE, INVITE, OTHER_INVITE)),
                "v2", true, OTHER_INSTITUTE);
        assertOutsideTheRule(guard -> guard.checkV2(v2(user(ACCOUNT), null, INSTITUTE, INVITE, "invite-3", OTHER_INVITE)),
                "v2", true, OTHER_INSTITUTE);
        // The first line's link belongs to institute 2.
        assertOutsideTheRule(guard -> guard.checkV2(v2(null, ACCOUNT, INSTITUTE, OTHER_INVITE, INVITE)),
                "v2", true, OTHER_INSTITUTE);
        // A line without a link enrols into the request's institute, here institute 2.
        assertOutsideTheRule(guard -> guard.checkV2(v2(null, ACCOUNT, OTHER_INSTITUTE, INVITE, null)),
                "v2", true, OTHER_INSTITUTE);
        // A line that is no line at all is read as one without a link.
        MultiPackageLearnerEnrollRequestDTO holed = v2(null, ACCOUNT, INSTITUTE, INVITE);
        holed.getLearnerPackageSessionEnrollments().add(null);
        assertGoesOnUnremarked(guard -> guard.checkV2(holed));
        // Without a login the line names the first line's institute.
        noLogin();
        assertOutsideTheRule(guard -> guard.checkV2(v2(null, ACCOUNT, INSTITUTE, OTHER_INVITE, INVITE)),
                "v2", false, OTHER_INSTITUTE);
        // The account itself may order across institutes: it is its own enrolment.
        signedIn(principal(ACCOUNT, "STUDENT"));
        assertGoesOnUnremarked(guard -> guard.checkV2(v2(null, ACCOUNT, INSTITUTE, INVITE, OTHER_INVITE)));
    }

    @Test
    @DisplayName("a platform super admin may name an account from any sign-in; the root flag alone admits nobody")
    void aPlatformSuperAdmin() {
        clientId(null);
        signedIn(principal("platform-admin"));
        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist("platform-admin")) {
            for (Consumer<EnrollNamedUserGuard> request : namedRequests(INSTITUTE, INVITE)) {
                assertGoesOnUnremarked(request);
            }
            assertGoesOnUnremarked(guard -> guard.checkV2(v2(null, ACCOUNT, null, INVITE, OTHER_INVITE)));
            // No institute anywhere: nobody is staff of it, a platform super admin needs none.
            for (Consumer<EnrollNamedUserGuard> request : namedRequests(null, null)) {
                assertGoesOnUnremarked(request);
            }
            verifyNoInteractions(invites);
        }
        // Not on the list.
        assertOutsideTheRule(namedRequests(INSTITUTE, INVITE).get(0), "v1", true, INSTITUTE);
    }

    // ---- calls of our own services -------------------------------------------------------------

    @Test
    @DisplayName("a call with valid client credentials is not looked at further with any value: no line, no refusal, no link lookup")
    void aCallOfAnOwnService() {
        serviceCall(SERVICE, SIGNATURE);
        noLogin();
        List<Consumer<EnrollNamedUserGuard>> requests = new ArrayList<>(namedRequests(INSTITUTE, INVITE));
        requests.addAll(namedRequests(OTHER_INSTITUTE, INVITE));
        requests.addAll(namedRequests(null, null));
        requests.add(guard -> guard.checkV2(v2(null, ACCOUNT, INSTITUTE, INVITE, OTHER_INVITE, null)));
        for (Consumer<EnrollNamedUserGuard> request : requests) {
            assertGoesOnUnremarked(request);
        }
        // The same with a sign-in beside the credentials that is not the account's.
        signedIn(principal("user-2", "STUDENT"));
        for (Consumer<EnrollNamedUserGuard> request : requests) {
            assertGoesOnUnremarked(request);
        }
        verifyNoInteractions(invites);

        // The same requests without the credentials are outside the rule.
        clientId(null);
        noLogin();
        for (int i = 0; i < ROUTES.size(); i++) {
            assertOutsideTheRule(requests.get(i), ROUTES.get(i), false, INSTITUTE);
        }
    }

    @Test
    @DisplayName("the credentials are checked once for a request, by one read of the client's secret; the account itself needs none")
    void theCredentialsAreCheckedOnce() {
        serviceCall(SERVICE, SIGNATURE);
        noLogin();
        guard("log").checkV2(v2(null, ACCOUNT, INSTITUTE, INVITE, OTHER_INVITE));
        verify(clients, times(1)).findSecretKeys(SERVICE);
        // off, and a request that names nobody: not even that.
        guard("off").checkV1(v1(user(ACCOUNT), INSTITUTE, INVITE));
        guard("enforce").checkV1(v1(user(null), INSTITUTE, INVITE));
        signedIn(principal(ACCOUNT, "STUDENT"));
        guard("enforce").checkV1(v1(user(ACCOUNT), INSTITUTE, INVITE));
        verifyNoMoreInteractions(clients);
        assertEquals(List.of(), written());
    }

    @Test
    @DisplayName("client credentials that are missing, incomplete, empty or wrong are none: the caller is an anonymous one")
    void credentialsThatAreNotValid() {
        noLogin();
        List<Runnable> calls = List.of(
                () -> serviceCall(null),
                () -> serviceCall(SERVICE),
                () -> serviceCall(null, SIGNATURE),
                () -> serviceCall("", ""),
                () -> serviceCall(SERVICE, ""),
                () -> serviceCall("", SIGNATURE),
                () -> serviceCall(SERVICE, "signature-2"),
                () -> serviceCall(SERVICE, SIGNATURE + " "),
                () -> serviceCall("AUTH_SERVICE", SIGNATURE),
                () -> serviceCall("unknown_service", SIGNATURE),
                // A header sent twice counts by its first value.
                () -> serviceCall(SERVICE, "signature-2", SIGNATURE),
                // No request at all on this thread.
                RequestContextHolder::resetRequestAttributes);
        List<Consumer<EnrollNamedUserGuard>> requests = namedRequests(INSTITUTE, INVITE);
        for (Runnable call : calls) {
            call.run();
            for (int i = 0; i < requests.size(); i++) {
                assertOutsideTheRule(requests.get(i), ROUTES.get(i), false, INSTITUTE);
            }
        }
    }

    @Test
    @DisplayName("client credentials that cannot be checked are none: the caller is an anonymous one")
    void credentialsThatCannotBeChecked() {
        noLogin();
        serviceCall(SERVICE, SIGNATURE);
        when(clients.findSecretKeys(SERVICE)).thenThrow(new IllegalStateException("down"));
        List<Consumer<EnrollNamedUserGuard>> requests = namedRequests(INSTITUTE, INVITE);
        for (int i = 0; i < requests.size(); i++) {
            assertOutsideTheRule(requests.get(i), ROUTES.get(i), false, INSTITUTE);
        }
        // The check itself throws.
        OpenRouteGuard failing = mock(OpenRouteGuard.class);
        when(failing.isInternalClient(any())).thenThrow(new IllegalStateException("down"));
        for (int i = 0; i < requests.size(); i++) {
            Consumer<EnrollNamedUserGuard> request = requests.get(i);
            String line = NOT_CALLER + " route=" + ROUTES.get(i) + " signed_in=false institute=" + INSTITUTE;
            logs.list.clear();
            assertDoesNotThrow(() -> request.accept(new EnrollNamedUserGuard(failing, validator, invites, "log")));
            assertThrows(ForbiddenException.class,
                    () -> request.accept(new EnrollNamedUserGuard(failing, validator, invites, "enforce")));
            assertEquals(List.of(line + " mode=log", line + " mode=enforce"), written());
        }
        verify(failing, times(2 * requests.size())).isInternalClient(any());
    }

    // ---- what is read of an enrol link ----------------------------------------------------------

    @Test
    @DisplayName("of an enrol link only the institute's id is asked for, whoever calls; the link itself is never loaded")
    void onlyTheInstituteIdOfALinkIsRead() {
        List<Consumer<EnrollNamedUserGuard>> requests = new ArrayList<>(namedRequests(INSTITUTE, INVITE));
        requests.addAll(namedRequests(INSTITUTE, "invite-gone"));
        requests.add(guard -> guard.checkV2(v2(null, ACCOUNT, INSTITUTE, INVITE, OTHER_INVITE, "invite-gone", null)));
        for (CustomUserDetails caller : Arrays.asList(null, principal(ACCOUNT, "STUDENT"),
                principal("user-2", "STUDENT"), principal("admin-1", "ADMIN"))) {
            noLogin();
            if (caller != null) {
                signedIn(caller);
            }
            for (Consumer<EnrollNamedUserGuard> request : requests) {
                request.accept(guard("log"));
                try {
                    request.accept(guard("enforce"));
                } catch (ForbiddenException outsideTheRule) {
                    assertEquals(REFUSAL, outsideTheRule.getMessage());
                }
            }
        }
        verify(invites, never()).findById(any());
        List<String> asked = mockingDetails(invites).getInvocations().stream()
                .map(call -> call.getMethod().getName()).distinct().toList();
        assertEquals(List.of("findInstituteIdById"), asked);
    }

    // ---- lookups that fail ---------------------------------------------------------------------

    @Test
    @DisplayName("the enrol link cannot be read: log lets the request through, enforce answers 503, and the line names the failure alone")
    void theLinkLookupFails() {
        when(invites.findInstituteIdById(INVITE)).thenThrow(new IllegalStateException("link of user-1 at inst-1"));
        List<Consumer<EnrollNamedUserGuard>> requests = namedRequests(INSTITUTE, INVITE);
        noLogin();
        for (int i = 0; i < requests.size(); i++) {
            assertNotChecked(this::guard, requests.get(i), ROUTES.get(i), "IllegalStateException");
        }
        signedIn(principal("admin-1", "ADMIN"));
        for (int i = 0; i < requests.size(); i++) {
            assertNotChecked(this::guard, requests.get(i), ROUTES.get(i), "IllegalStateException");
        }
        // The first line's link can be read, a later one's cannot.
        invite("invite-3", INSTITUTE);
        assertNotChecked(this::guard, guard -> guard.checkV2(v2(null, ACCOUNT, INSTITUTE, "invite-3", INVITE)),
                "v2", "IllegalStateException");
        // The account itself and a call of an own service need no lookup.
        signedIn(principal(ACCOUNT, "STUDENT"));
        for (Consumer<EnrollNamedUserGuard> request : requests) {
            assertGoesOnUnremarked(request);
        }
        noLogin();
        serviceCall(SERVICE, SIGNATURE);
        for (Consumer<EnrollNamedUserGuard> request : requests) {
            assertGoesOnUnremarked(request);
        }
        // A caller who can be checked and is outside the rule is answered 403, not 503.
        clientId(INSTITUTE);
        assertOutsideTheRule(namedRequests(INSTITUTE, "invite-3").get(0), "v1", false, INSTITUTE);
    }

    @Test
    @DisplayName("the caller or the staff rule cannot be read: log lets the request through, enforce answers 503, and the line names the failure alone")
    void theCallerCannotBeRead() {
        List<Consumer<EnrollNamedUserGuard>> requests = namedRequests(INSTITUTE, INVITE);
        InstituteAccessValidator staffRule = mock(InstituteAccessValidator.class);
        OpenRouteGuard failing = mock(OpenRouteGuard.class);
        when(failing.signedInUser()).thenThrow(new IllegalStateException("no context"));
        for (int i = 0; i < requests.size(); i++) {
            assertNotChecked(mode -> new EnrollNamedUserGuard(failing, staffRule, invites, mode),
                    requests.get(i), ROUTES.get(i), "IllegalStateException");
        }

        // A signed-in caller who is not the account: the staff rule fails, then the super admin list.
        signedIn(principal("admin-1", "ADMIN"));
        when(staffRule.isStaffOfInstitute(any(), any())).thenThrow(new UnsupportedOperationException("no roles"));
        for (int i = 0; i < requests.size(); i++) {
            assertNotChecked(mode -> new EnrollNamedUserGuard(openRouteGuard, staffRule, invites, mode),
                    requests.get(i), ROUTES.get(i), "UnsupportedOperationException");
        }
        when(staffRule.isPlatformSuperAdmin(any())).thenThrow(new IllegalArgumentException("no list"));
        for (int i = 0; i < requests.size(); i++) {
            assertNotChecked(mode -> new EnrollNamedUserGuard(openRouteGuard, staffRule, invites, mode),
                    requests.get(i), ROUTES.get(i), "IllegalArgumentException");
        }
    }

    // ---- the switch and the line ---------------------------------------------------------------

    @Test
    @DisplayName("off looks at nothing: not the request, not the caller, not the link")
    void offLooksAtNothing() {
        OpenRouteGuard callerReader = mock(OpenRouteGuard.class);
        InstituteAccessValidator staffRule = mock(InstituteAccessValidator.class);
        LearnerEnrollRequestDTO request5 = mock(LearnerEnrollRequestDTO.class);
        MultiPackageLearnerEnrollRequestDTO request6 = mock(MultiPackageLearnerEnrollRequestDTO.class);
        for (String mode : List.of("off", " OFF ", "Off")) {
            EnrollNamedUserGuard off = new EnrollNamedUserGuard(callerReader, staffRule, invites, mode);
            off.checkV1(request5);
            off.checkV2(request6);
        }
        verifyNoInteractions(callerReader, staffRule, invites, request5, request6);
        assertEquals(List.of(), written());

        // log does read them.
        when(request5.getUser()).thenReturn(user(ACCOUNT));
        when(request5.getInstituteId()).thenReturn(INSTITUTE);
        new EnrollNamedUserGuard(callerReader, staffRule, invites, "log").checkV1(request5);
        verify(callerReader).signedInUser();
        assertEquals(List.of(NOT_CALLER + " route=v1 signed_in=false institute=" + INSTITUTE + " mode=log"), written());
    }

    @Test
    @DisplayName("only the value enforce refuses and only off is silent; a missing or unknown value means log")
    void switchValues() {
        noLogin();
        Consumer<EnrollNamedUserGuard> request = namedRequests(INSTITUTE, INVITE).get(0);
        String line = NOT_CALLER + " route=v1 signed_in=false institute=" + INSTITUTE;
        for (String mode : Arrays.asList(null, "", "  ", "log", "LOG", " Log ", "on", "true", "enforced", "offf",
                "full", "minimal")) {
            logs.list.clear();
            assertDoesNotThrow(() -> request.accept(guard(mode)), String.valueOf(mode));
            assertEquals(List.of(line + " mode=log"), written(), String.valueOf(mode));
        }
        for (String mode : List.of("enforce", " Enforce ", "ENFORCE")) {
            logs.list.clear();
            assertThrows(ForbiddenException.class, () -> request.accept(guard(mode)), mode);
            assertEquals(List.of(line + " mode=enforce"), written(), mode);
        }
        for (String mode : List.of("off", " Off ", "OFF")) {
            logs.list.clear();
            assertDoesNotThrow(() -> request.accept(guard(mode)), mode);
            assertEquals(List.of(), written(), mode);
        }
    }

    @Test
    @DisplayName("the switch is log unless the deployment sets SECURITY_ENROL_NAMED_USER_MODE")
    void theSwitchIsLogUnlessTheDeploymentSaysSo() throws Exception {
        Properties declared = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        assertEquals("${SECURITY_ENROL_NAMED_USER_MODE:log}", declared.getProperty("security.enrol-named-user.mode"));
        assertEquals(1, EnrollNamedUserGuard.class.getConstructors().length);
        Value read = EnrollNamedUserGuard.class.getConstructors()[0].getParameters()[3].getAnnotation(Value.class);
        assertEquals("${security.enrol-named-user.mode:log}", read.value());

        MockEnvironment deployment = new MockEnvironment();
        deployment.getPropertySources().addLast(new PropertiesPropertySource("application", declared));
        assertEquals("log", deployment.resolveRequiredPlaceholders(read.value()));
        deployment.setProperty("SECURITY_ENROL_NAMED_USER_MODE", "enforce");
        assertEquals("enforce", deployment.resolveRequiredPlaceholders(read.value()));
        // Without the properties file the code's own default is log too.
        assertEquals("log", new MockEnvironment().resolveRequiredPlaceholders(read.value()));
    }

    @Test
    @DisplayName("the value in use is written once when the service starts")
    void theValueIsWrittenAtStartup() throws Exception {
        assertTrue(EnrollNamedUserGuard.class.isAnnotationPresent(Component.class));
        assertTrue(EnrollNamedUserGuard.class.getDeclaredMethod("logSetting").isAnnotationPresent(PostConstruct.class));
        for (String[] valueAndLine : new String[][] {{"log", "log"}, {"enforce", "enforce"}, {"off", "off"},
                {" ENFORCE ", "enforce"}, {"anything else", "log"}, {null, "log"}}) {
            logs.list.clear();
            EnrollNamedUserGuard started = guard(valueAndLine[0]);
            assertEquals(List.of(), written());
            started.logSetting();
            assertEquals(List.of("Enrolment of an account named by its id: security.enrol-named-user.mode="
                    + valueAndLine[1] + "."), written());
            assertEquals(Level.INFO, logs.list.get(0).getLevel());
        }
    }

    @Test
    @DisplayName("the line carries fixed words and one institute id, the link's or else the request's own, written only as 1 to 64 letters, digits, _ and -; nothing of the person")
    void theLineCarriesNoOtherText() {
        noLogin();
        // The link is unknown: the request's own institute id is written, up to 64 of those characters.
        String longest = "Inst_9-" + "x".repeat(57);
        guard("log").checkV1(v1(user(ACCOUNT), longest, "invite-gone"));
        guard("log").checkV2(v2(null, ACCOUNT, "Inst_9-", "invite-gone"));
        // The link is known: its institute is written, whatever the request says.
        guard("log").checkV1(v1(user(ACCOUNT), longest, INVITE));
        assertEquals(List.of(
                NOT_CALLER + " route=v1 signed_in=false institute=" + longest + " mode=log",
                NOT_CALLER + " route=v2 signed_in=false institute=Inst_9- mode=log",
                NOT_CALLER + " route=v1 signed_in=false institute=" + INSTITUTE + " mode=log"), written());

        // An id of any other form is written as the word invalid.
        logs.list.clear();
        UserDTO named = user("user-1\n" + NOT_CALLER + " route=v9");
        guard("log").checkV1(v1(named, "inst 1\r\n" + NOT_CALLER + " route=v9 signed_in=true", null));
        guard("log").checkV2(v2(null, ACCOUNT, "x".repeat(65), (String) null));
        invite("invite-odd", "inst-2\tand more");
        signedIn(principal("admin\n1", "ADMIN"));
        guard("log").checkV2(v2(user(ACCOUNT), null, INSTITUTE, "invite-odd"));
        assertEquals(List.of(
                NOT_CALLER + " route=v1 signed_in=false institute=invalid mode=log",
                NOT_CALLER + " route=v2 signed_in=false institute=invalid mode=log",
                NOT_CALLER + " route=v2 signed_in=true institute=invalid mode=log"), written());

        logs.list.clear();
        noLogin();
        guard("log").checkV1(v1(user(ACCOUNT), INSTITUTE, INVITE));
        String line = written().get(0);
        assertEquals(NOT_CALLER + " route=v1 signed_in=false institute=" + INSTITUTE + " mode=log", line);
        for (String ofThePerson : List.of(ACCOUNT, "asha", "example.com", "919999999999", "Asha Rao", INVITE)) {
            assertFalse(line.contains(ofThePerson), ofThePerson);
        }
    }
}
