package vacademy.io.notification_service.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import vacademy.io.common.auth.dto.UserServiceDTO;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.util.SuperAdminAuthUtil;
import vacademy.io.common.exceptions.VacademyException;

import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mockStatic;

/**
 * Which callers receive the staff addresses of an answer that needs no sign-in, for each value of
 * {@code open.staff-addresses.answer}, and the line a caller with a sign-in token writes.
 */
class OpenStaffAddressesTest {

    private static final String INSTITUTE = "inst-1";
    private static final String OTHER = "inst-2";
    private static final String SUPER_ADMIN_ID = "ops-1";
    private static final String ROUTE = OpenStaffAddresses.SETTINGS;

    private OpenStaffAddresses rule;
    private long now = 1_700_000_000_000L;
    private ListAppender<ILoggingEvent> logs;
    private Logger logger;

    @BeforeEach
    void setUp() {
        rule = new OpenStaffAddresses();
        rule.clock = () -> now;
        logger = (Logger) LoggerFactory.getLogger(OpenStaffAddresses.class);
        logger.setLevel(Level.INFO);
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
        logger.setLevel(null);
        SecurityContextHolder.clearContext();
    }

    private static CustomUserDetails account(String userId, boolean root, String... authorities) {
        UserServiceDTO dto = new UserServiceDTO();
        dto.setUserId(userId);
        dto.setUsername(userId);
        dto.setFullName("Test User");
        dto.setRootUser(root);
        dto.setAuthorities(List.of(authorities));
        return new CustomUserDetails(dto);
    }

    /** A request with no sign-in token. */
    private static MockHttpServletRequest anonymous() {
        SecurityContextHolder.clearContext();
        return request(null, false);
    }

    /** A request that carries a sign-in token from which no caller was read. */
    private static MockHttpServletRequest tokenNotAccepted() {
        SecurityContextHolder.clearContext();
        return request(INSTITUTE, true);
    }

    /** A request of {@code caller}, signed in with {@code clientId} as the institute header. */
    private static MockHttpServletRequest signedIn(CustomUserDetails caller, String clientId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(caller, null, caller.getAuthorities()));
        return request(clientId, true);
    }

    private static MockHttpServletRequest request(String clientId, boolean token) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (clientId != null) {
            request.addHeader("clientId", clientId);
        }
        if (token) {
            request.addHeader("Authorization", "Bearer header.payload.signature");
        }
        return request;
    }

    /** Puts {@code userId} on the platform allowlist, which a unit test cannot set, for the returned scope. */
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

    private List<String> lines() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private static String line(String reason, String institute, boolean applied) {
        return "OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=" + reason + " institute=" + institute
                + " applied=" + applied;
    }

    private boolean reduced(String value, MockHttpServletRequest request) {
        rule.answer = value;
        return rule.reducedFor(ROUTE, INSTITUTE, request);
    }

    // ── callers without a token ───────────────────────────────────────────────

    @Test
    @DisplayName("no token: the whole answer with full, the reduced answer with minimal, and no line either way")
    void callerWithoutToken() {
        assertFalse(reduced("full", anonymous()));
        assertTrue(reduced("minimal", anonymous()));
        assertTrue(lines().isEmpty());
    }

    @Test
    @DisplayName("a request without a request object is a request without a token")
    void noRequestObject() {
        assertFalse(reduced("full", null));
        assertTrue(reduced("minimal", null));
        assertTrue(lines().isEmpty());
    }

    // ── staff of the institute ────────────────────────────────────────────────

    @Test
    @DisplayName("staff of the institute receive the whole answer with either value, and write no line")
    void staffOfTheInstitute() {
        for (String role : List.of("ADMIN", "TEACHER", "COUNSELLOR", "ACCOUNTS")) {
            assertFalse(reduced("minimal", signedIn(account("staff-1", false, role), INSTITUTE)), role);
            assertFalse(reduced("full", signedIn(account("staff-1", false, role), INSTITUTE)), role);
        }
        // A learner role beside a staff role does not take the staff role away.
        assertFalse(reduced("minimal", signedIn(account("staff-1", false, "STUDENT", "TEACHER"), INSTITUTE)));
        assertTrue(lines().isEmpty());
    }

    @Test
    @DisplayName("staff signed in without a token header (the caller is already on the request) receive the whole answer")
    void staffWithoutTheHeader() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                account("staff-1", false, "ADMIN"), null, AuthorityUtils.createAuthorityList("ADMIN")));

        assertFalse(reduced("minimal", request(INSTITUTE, false)));
        assertFalse(reduced("full", request(INSTITUTE, false)));
        assertTrue(lines().isEmpty());
    }

    @Test
    @DisplayName("a platform super admin receives the whole answer of any institute")
    void platformSuperAdmin() {
        CustomUserDetails superAdmin = account(SUPER_ADMIN_ID, false);

        try (MockedStatic<SuperAdminAuthUtil> ignored = allowlist(SUPER_ADMIN_ID)) {
            assertFalse(reduced("minimal", signedIn(superAdmin, OTHER)));
            assertFalse(reduced("minimal", signedIn(superAdmin, null)));
            // The allowlist names one account, not every account without a role.
            assertTrue(reduced("minimal", signedIn(account("visitor-1", false), OTHER)));
        }
        assertEquals(List.of(line("other_institute", INSTITUTE, true)), lines());
    }

    @Test
    @DisplayName("without the allowlist the same account is answered like any account with no role here")
    void superAdminIdWithoutTheAllowlist() {
        assertTrue(reduced("minimal", signedIn(account(SUPER_ADMIN_ID, false), OTHER)));

        assertEquals(List.of(line("other_institute", INSTITUTE, true)), lines());
    }

    @Test
    @DisplayName("the root flag of an account decides nothing")
    void rootFlagDecidesNothing() {
        assertTrue(reduced("minimal", signedIn(account("learner-1", true, "STUDENT"), INSTITUTE)));
        assertFalse(reduced("minimal", signedIn(account("staff-1", false, "ADMIN"), INSTITUTE)));
        // The same learner without the flag is answered the same way.
        assertTrue(reduced("minimal", signedIn(account("learner-1", false, "STUDENT"), INSTITUTE)));
        // And the flag does not open another institute's answer.
        assertTrue(reduced("minimal", signedIn(account("staff-2", true, "ADMIN"), OTHER)));
    }

    // ── callers with a token who are not staff of the institute ───────────────

    @Test
    @DisplayName("minimal: a learner of the institute receives the reduced answer and writes reason=not_staff")
    void learnerWithMinimal() {
        assertTrue(reduced("minimal", signedIn(account("learner-1", false, "STUDENT"), INSTITUTE)));

        assertEquals(List.of(line("not_staff", INSTITUTE, true)), lines());
        assertEquals(Level.WARN, logs.list.get(0).getLevel());
    }

    @Test
    @DisplayName("full: the same learner receives the whole answer and the line says applied=false")
    void learnerWithFull() {
        assertFalse(reduced("full", signedIn(account("learner-1", false, "STUDENT"), INSTITUTE)));

        assertEquals(List.of(line("not_staff", INSTITUTE, false)), lines());
        assertEquals(Level.WARN, logs.list.get(0).getLevel());
    }

    @Test
    @DisplayName("an account whose roles in the institute are all learner roles is not staff of it")
    void learnerRolesOnly() {
        for (String role : List.of("STUDENT", "PARENT", "GUARDIAN", "student")) {
            assertTrue(reduced("minimal", signedIn(account("family-1", false, role), INSTITUTE)), role);
        }
        assertTrue(reduced("minimal", signedIn(account("family-1", false, "STUDENT", "PARENT"), INSTITUTE)));

        assertEquals(List.of(line("not_staff", INSTITUTE, true)), lines());
    }

    @Test
    @DisplayName("minimal: staff signed in for another institute receive the reduced answer and write reason=other_institute")
    void staffOfAnotherInstituteWithMinimal() {
        assertTrue(reduced("minimal", signedIn(account("staff-2", false, "ADMIN"), OTHER)));

        assertEquals(List.of(line("other_institute", INSTITUTE, true)), lines());
    }

    @Test
    @DisplayName("full: the same caller receives the whole answer and the line says applied=false")
    void staffOfAnotherInstituteWithFull() {
        assertFalse(reduced("full", signedIn(account("staff-2", false, "ADMIN"), OTHER)));

        assertEquals(List.of(line("other_institute", INSTITUTE, false)), lines());
    }

    @Test
    @DisplayName("a request that names no institute, or an account with no role in this one, is reason=other_institute")
    void noInstituteNamedOrNoRoleInIt() {
        assertTrue(reduced("minimal", signedIn(account("staff-2", false, "ADMIN"), null)));
        now += 60_000;
        assertTrue(reduced("minimal", signedIn(account("staff-2", false, "ADMIN"), " ")));
        now += 60_000;
        assertTrue(reduced("minimal", signedIn(account("visitor-1", false), INSTITUTE)));

        assertEquals(List.of(line("other_institute", INSTITUTE, true), line("other_institute", INSTITUTE, true),
                line("other_institute", INSTITUTE, true)), lines());
    }

    @Test
    @DisplayName("minimal: a token from which no caller was read gets the reduced answer and writes reason=token_not_accepted")
    void tokenNotAcceptedWithMinimal() {
        assertTrue(reduced("minimal", tokenNotAccepted()));

        assertEquals(List.of(line("token_not_accepted", INSTITUTE, true)), lines());
    }

    @Test
    @DisplayName("full: the same request gets the whole answer and the line says applied=false")
    void tokenNotAcceptedWithFull() {
        assertFalse(reduced("full", tokenNotAccepted()));

        assertEquals(List.of(line("token_not_accepted", INSTITUTE, false)), lines());
    }

    @Test
    @DisplayName("the stand-in for a caller who is not signed in is not a caller")
    void notSignedInStandIn() {
        MockHttpServletRequest withToken = request(INSTITUTE, true);
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
                "key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));

        assertTrue(reduced("minimal", withToken));
        assertTrue(reduced("minimal", request(INSTITUTE, false)));

        assertEquals(List.of(line("token_not_accepted", INSTITUTE, true)), lines());
    }

    @Test
    @DisplayName("a caller without an account id is not a caller")
    void callerWithoutAnId() {
        assertTrue(reduced("minimal", signedIn(account(null, false, "ADMIN"), INSTITUTE)));

        assertEquals(List.of(line("token_not_accepted", INSTITUTE, true)), lines());
    }

    @Test
    @DisplayName("a header that is not a bearer token is a request without a token")
    void otherAuthorizationHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Basic dXNlcjpwYXNz");

        assertFalse(reduced("full", request));
        assertTrue(reduced("minimal", request));
        assertTrue(lines().isEmpty());
    }

    // ── the line ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("the line is written at most once a minute per reason")
    void lineAtMostOnceAMinutePerReason() {
        rule.answer = "minimal";
        rule.reducedFor(ROUTE, INSTITUTE, tokenNotAccepted());
        now += 59_999;
        rule.reducedFor(ROUTE, OTHER, tokenNotAccepted());
        assertEquals(List.of(line("token_not_accepted", INSTITUTE, true)), lines());

        // Another reason has its own minute.
        rule.reducedFor(ROUTE, INSTITUTE, signedIn(account("learner-1", false, "STUDENT"), INSTITUTE));
        assertEquals(List.of(line("token_not_accepted", INSTITUTE, true), line("not_staff", INSTITUTE, true)),
                lines());

        now += 1;
        rule.reducedFor(ROUTE, OTHER, tokenNotAccepted());
        assertEquals(List.of(line("token_not_accepted", INSTITUTE, true), line("not_staff", INSTITUTE, true),
                line("token_not_accepted", OTHER, true)), lines());
    }

    @Test
    @DisplayName("every request is answered by the rule, also when its line is not written")
    void answerDoesNotDependOnTheLine() {
        rule.answer = "minimal";
        for (int i = 0; i < 5; i++) {
            assertTrue(rule.reducedFor(ROUTE, INSTITUTE, tokenNotAccepted()));
        }
        assertEquals(1, lines().size());
    }

    @Test
    @DisplayName("another route word has its own minute")
    void lineIsPerRoute() {
        rule.answer = "minimal";
        rule.reducedFor(ROUTE, INSTITUTE, tokenNotAccepted());
        rule.reducedFor("other-route", INSTITUTE, tokenNotAccepted());

        assertEquals(List.of(line("token_not_accepted", INSTITUTE, true),
                "OPEN_STAFF_ADDRESSES_REDUCED route=other-route reason=token_not_accepted institute=inst-1 applied=true"),
                lines());
    }

    @Test
    @DisplayName("the line holds fixed words and the institute id; an id of another form is written as invalid")
    void lineHoldsNoOtherText() {
        rule.answer = "minimal";
        CustomUserDetails learner = account("learner-1", false, "STUDENT");
        learner.setUsername("learner@example.com");
        MockHttpServletRequest request = signedIn(learner, "someone@example.com");

        assertTrue(rule.reducedFor(ROUTE, "someone@example.com", request));

        assertEquals(List.of("OPEN_STAFF_ADDRESSES_REDUCED route=settings reason=not_staff institute=invalid applied=true"),
                lines());
        assertFalse(lines().get(0).contains("@"));
        assertFalse(lines().get(0).contains("learner-1"));
        assertFalse(lines().get(0).contains("header.payload.signature"));
    }

    @Test
    @DisplayName("an institute id is written as it is only when it is letters, digits, _ and -, at most 64")
    void idsInTheLine() {
        assertEquals("inst-1", OpenStaffAddresses.logId("inst-1"));
        assertEquals("0a1B_2c-3", OpenStaffAddresses.logId("0a1B_2c-3"));
        assertEquals("a".repeat(64), OpenStaffAddresses.logId("a".repeat(64)));
        assertEquals("invalid", OpenStaffAddresses.logId("a".repeat(65)));
        assertEquals("invalid", OpenStaffAddresses.logId(""));
        assertEquals("invalid", OpenStaffAddresses.logId("inst 1"));
        assertEquals("invalid", OpenStaffAddresses.logId("inst-1\nOPEN_STAFF_ADDRESSES_REDUCED"));
        assertNull(OpenStaffAddresses.logId(null));
    }

    // ── the value ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("only the value minimal reduces an answer; any other value is read as full")
    void otherValuesAreReadAsFull() {
        for (String value : Arrays.asList(null, "", " ", "FULL", "min", "log", "enforce", "true")) {
            rule.answer = value;
            assertFalse(rule.minimal(), "value: " + value);
            assertFalse(rule.reducedFor(ROUTE, INSTITUTE, anonymous()), "value: " + value);
        }
        for (String value : List.of("minimal", "MINIMAL", " minimal ")) {
            rule.answer = value;
            assertTrue(rule.minimal(), "value: " + value);
            assertTrue(rule.reducedFor(ROUTE, INSTITUTE, anonymous()), "value: " + value);
        }
    }

    @Test
    @DisplayName("the value is full unless the deployment sets OPEN_STAFF_ADDRESSES_ANSWER")
    void fullUnlessTheDeploymentSaysOtherwise() throws Exception {
        Properties declared = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            declared.load(in);
        }
        assertEquals("${OPEN_STAFF_ADDRESSES_ANSWER:full}", declared.getProperty(OpenStaffAddresses.PROPERTY));
        Value read = OpenStaffAddresses.class.getDeclaredField("answer").getAnnotation(Value.class);
        assertEquals("${open.staff-addresses.answer:full}", read.value());
        assertEquals("full", new OpenStaffAddresses().answer);

        MockEnvironment deployment = new MockEnvironment();
        deployment.getPropertySources().addLast(new PropertiesPropertySource("application", declared));
        assertEquals("full", deployment.resolveRequiredPlaceholders(read.value()));
        deployment.setProperty("OPEN_STAFF_ADDRESSES_ANSWER", "minimal");
        assertEquals("minimal", deployment.resolveRequiredPlaceholders(read.value()));
    }

    @Test
    @DisplayName("the value in force is written once when the service starts")
    void valueIsWrittenAtStartup() {
        rule.afterPropertiesSet();
        rule.answer = " MINIMAL ";
        rule.afterPropertiesSet();
        rule.answer = "min";
        rule.afterPropertiesSet();

        assertEquals(List.of(
                "Staff addresses in answers that need no sign-in: open.staff-addresses.answer=full.",
                "Staff addresses in answers that need no sign-in: open.staff-addresses.answer=minimal.",
                "Staff addresses in answers that need no sign-in: open.staff-addresses.answer=full."), lines());
        assertTrue(logs.list.stream().allMatch(event -> event.getLevel() == Level.INFO));
    }
}
