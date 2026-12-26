package vacademy.io.admin_core_service.core.security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.auth.service.JwtService;
import vacademy.io.common.exceptions.ForbiddenException;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CallerRouteRulesTest {

    private final InstituteAccessValidator validator = mock(InstituteAccessValidator.class);
    private final RecordInstituteResolver records = mock(RecordInstituteResolver.class);
    private final GuardianAccessGuard guardians = mock(GuardianAccessGuard.class);
    private final CustomUserDetails learner = user("learner");
    private final CustomUserDetails teacher = user("teacher");

    private static CustomUserDetails user(String id) {
        CustomUserDetails user = mock(CustomUserDetails.class);
        when(user.getUserId()).thenReturn(id);
        return user;
    }

    @BeforeEach
    void setUp() {
        when(validator.isStaffOfInstitute(teacher, "a")).thenReturn(true);
        when(records.ofPerson("classmate")).thenReturn(List.of("a"));
        when(records.ofPerson("elsewhere")).thenReturn(List.of("b"));
    }

    private boolean passes(String mode, CustomUserDetails user, String path, String... params) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin-core-service" + path);
        request.setAttribute("user", user);
        request.addHeader("clientId", "a");
        for (int i = 0; i < params.length; i += 2) {
            request.addParameter(params[i], params[i + 1]);
        }
        return new CallerRouteRules(validator, records, guardians, mode)
                .preHandle(request, new MockHttpServletResponse(), new Object());
    }

    private void refused(CustomUserDetails user, String path, String... params) {
        assertThrows(ForbiddenException.class, () -> passes("enforce", user, path, params), path);
        assertTrue(passes("log", user, path, params), "log mode only notes it");
    }

    /** As {@link #passes}, with the full path written as the client sent it. */
    private boolean sent(String mode, CustomUserDetails user, String uri, String... params) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.setAttribute("user", user);
        request.addHeader("clientId", "a");
        for (int i = 0; i < params.length; i += 2) {
            request.addParameter(params[i], params[i + 1]);
        }
        return new CallerRouteRules(validator, records, guardians, mode)
                .preHandle(request, new MockHttpServletResponse(), new Object());
    }

    @Test
    void onePersonsRecordsAreForThemTheirParentAndTheirStaff() {
        for (String path : List.of("/documents/v1/get-for-user", "/folder/v1/get", "/booking/v1/calendar",
                "/learner-tracking/v1/get-learner-video-activity-logs",
                "/learner-tracking/activity-log/question-slide/question-slide-activity-logs")) {
            assertTrue(passes("enforce", learner, path, "userId", "learner"));
            refused(learner, path, "userId", "classmate");
            assertTrue(passes("enforce", teacher, path, "userId", "classmate"));
            refused(teacher, path, "userId", "elsewhere");
        }
        when(guardians.isLinkedChild(learner, "classmate")).thenReturn(true);
        assertTrue(passes("enforce", learner, "/documents/v1/get-for-user", "userId", "classmate"));
    }

    @Test
    void dashboardScreensAreForStaff() {
        for (String path : List.of("/v1/telephony/numbers", "/timeline/v1/student/x", "/v1/counselor-pool/1",
                "/institute/v1/faculty/user-access", "/tag-management/institutes/a/tags",
                "/v1/learner-access/change", "/v1/learner-access/history", "/v1/communication/resend",
                "/v1/telephony/exotel/exophones", "/v1/agent/chat", "/system-files/v1/list", "/system-files/v1/access",
                "/learner-invitation/update-learner-invitation-response-status", "/applicant/v1/enquiry/search")) {
            refused(learner, path);
            assertTrue(passes("enforce", teacher, path));
        }
    }

    @Test
    void theResetMailTheResetLinkAndTheirTemplateAreForStaff() {
        for (String path : List.of("/learner-password-reset/v1/send", "/learner-password-reset/v1/link",
                "/learner-password-reset/v1/template-config")) {
            refused(learner, path, "instituteId", "a", "userId", "classmate");
            assertTrue(passes("off", learner, path, "instituteId", "a", "userId", "classmate"), path);
            for (String mode : List.of("enforce", "log", "off")) {
                assertTrue(passes(mode, teacher, path, "instituteId", "a", "userId", "classmate"), path);
            }
        }
        // The mail is sent with a POST.
        MockHttpServletRequest send = new MockHttpServletRequest("POST",
                "/admin-core-service/learner-password-reset/v1/send");
        send.setAttribute("user", learner);
        send.addHeader("clientId", "a");
        send.addParameter("instituteId", "a");
        send.addParameter("userId", "classmate");
        ForbiddenException refusal = assertThrows(ForbiddenException.class,
                () -> new CallerRouteRules(validator, records, guardians, "enforce")
                        .preHandle(send, new MockHttpServletResponse(), new Object()));
        assertEquals("Only staff of this institute can do this", refusal.getMessage());
    }

    @Test
    void otherRoutesAndFailedLookupsAreLeftAlone() {
        assertTrue(passes("enforce", learner, "/packages/v1/autocomplete"));
        assertTrue(passes("enforce", learner, "/learner-tracking/v1/slide-interaction", "slideId", "s"));
        assertTrue(passes("enforce", null, "/v1/telephony/numbers"));
        when(records.ofPerson(any())).thenThrow(new IllegalStateException("db"));
        assertTrue(passes("enforce", learner, "/documents/v1/get-for-user", "userId", "classmate"));
    }

    @Test
    void rolesInTheTokenCountWhenTheHeaderIsMissing() {
        Object admin = Map.of("a", Map.of("roles", List.of("ADMIN")), "b", Map.of("roles", List.of("STUDENT")));
        BiPredicate<String, String> any = (institute, role) -> true;
        assertTrue(CallerRouteRules.staffIn(admin, "a", any));
        assertTrue(CallerRouteRules.staffIn(admin, null, any));
        assertFalse(CallerRouteRules.staffIn(admin, "b", any));
        assertFalse(CallerRouteRules.staffIn(Map.of("a", Map.of("roles", List.of("STUDENT", "PARENT"))), null, any));
        assertFalse(CallerRouteRules.staffIn(null, "a", any));
        assertFalse(CallerRouteRules.staffIn(admin, "a", (institute, role) -> false));
        assertTrue(CallerRouteRules.staffIn(admin, "a", (institute, role) -> "a".equals(institute) && "ADMIN".equals(role)));
    }

    @Test
    void theInstituteInThePathIsTheOneChecked() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin-core-service/tag-management/institutes/b/tags");
        request.setAttribute("user", teacher);
        request.addHeader("clientId", "a");
        request.setAttribute(org.springframework.web.servlet.HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("instituteId", "b"));
        assertThrows(ForbiddenException.class, () -> new CallerRouteRules(validator, records, guardians, "enforce")
                .preHandle(request, new MockHttpServletResponse(), new Object()));
    }

    @Test
    void aPathWrittenWithEscapesGetsTheAnswerOfThePlainOne() {
        // One character of the route, of the service prefix, of an id; hex digits in either case.
        for (String uri : List.of("/admin-core-service/v1/telephony/numbers",
                "/admin-core-service/v1/telephony/n%75mbers", "/%61dmin-core-service/v1/telephony/numbers",
                "/admin-core-service/tag-%6danagement/institutes/a/tags",
                "/admin-core-service/tag-%6Danagement/institutes/a/tags",
                "/admin-core-service/timeline/v%31/student/x", "/admin-core-service/v1/counselor-p%6Fol/%31")) {
            assertThrows(ForbiddenException.class, () -> sent("enforce", learner, uri), uri);
            assertTrue(sent("log", learner, uri), uri);
            assertTrue(sent("enforce", teacher, uri), uri);
        }
        for (String uri : List.of("/admin-core-service/documents/v1/get-for-user",
                "/admin-core-service/d%6fcuments/v1/get-for-user", "/admin-core-service/d%6Fcuments/v1/get-for-user",
                "/%61dmin-core-service/folder/v1/get", "/admin-core-service/booking/v1/calend%61r")) {
            assertTrue(sent("enforce", learner, uri, "userId", "learner"), uri);
            assertThrows(ForbiddenException.class, () -> sent("enforce", learner, uri, "userId", "classmate"), uri);
            assertTrue(sent("enforce", teacher, uri, "userId", "classmate"), uri);
            assertThrows(ForbiddenException.class, () -> sent("enforce", teacher, uri, "userId", "elsewhere"), uri);
        }
        // A route the rules leave alone is left alone in every form.
        assertTrue(sent("enforce", learner, "/admin-core-service/packages/v1/autocomplete"));
        assertTrue(sent("enforce", learner, "/admin-core-service/p%61ckages/v1/autocomplete"));
        assertTrue(sent("enforce", learner, "/%61dmin-core-service/packages/v1/autocomplete"));
    }

    /** Stand-ins for the routes. */
    @RestController
    static class Routes {
        @RequestMapping({"/admin-core-service/v1/telephony/numbers", "/admin-core-service/documents/v1/get-for-user",
                "/admin-core-service/packages/v1/autocomplete"})
        String any() {
            return "ok";
        }

        @ExceptionHandler(ForbiddenException.class)
        @ResponseStatus(HttpStatus.FORBIDDEN)
        String refused() {
            return "refused";
        }
    }

    @Test
    void throughRealPathMatchingEveryFormOfAPathGetsTheSameAnswer() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new Routes()).addMappedInterceptors(
                new String[] {"/admin-core-service/**"}, new CallerRouteRules(validator, records, guardians, "enforce")).build();
        for (String uri : List.of("/admin-core-service/v1/telephony/numbers",
                "/admin-core-service/v1/telephony/n%75mbers", "/%61dmin-core-service/v1/telephony/numbers",
                "/admin-core-service/v%31/t%65lephony/numbers", "/admin-core-service/v1/telephony/nu%6dbers",
                "/admin-core-service/v1/telephony/nu%6Dbers",
                // a ";name=value" part of a segment is no part of the route
                "/admin-core-service/v1/telephony/numbers;x=y", "/admin-core-service;x=y/v1/telephony;x=y/numbers",
                "/admin-core-service/documents/v1/get-for-user?userId=classmate",
                "/admin-core-service/d%6fcuments/v1/get-for-user?userId=classmate",
                "/%61dmin-core-service/documents/v1/g%65t-for-user?userId=classmate",
                "/admin-core-service/documents;x=y/v1/get-for-user?userId=classmate")) {
            assertEquals(403, through(mvc, uri, learner), uri);
            assertEquals(200, through(mvc, uri, teacher), uri);
        }
        for (String uri : List.of("/admin-core-service/packages/v1/autocomplete",
                "/admin-core-service/p%61ckages/v1/autocomplete", "/%61dmin-core-service/packages/v1/autocomplete",
                "/admin-core-service/packages;x=y/v1/autocomplete")) {
            assertEquals(200, through(mvc, uri, learner), uri);
        }
    }

    /** The address is a URI, so it arrives exactly as it is written here. */
    private static int through(MockMvc mvc, String uri, CustomUserDetails user) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(URI.create(uri)).requestAttr("user", user).header("clientId", "a"))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void anEscapeIsReadOnceAndAPathThatCannotBeReadIsNotPassed() {
        // "%2575" reads as the text "%75", which names no staff screen; it is not read again as "u".
        assertTrue(sent("enforce", learner, "/admin-core-service/v1/telephony/n%2575mbers"));
        for (String uri : List.of("/admin-core-service/v1/telephony/%zz", "/admin-core-service/packages/v1/x%4")) {
            assertThrows(ForbiddenException.class, () -> sent("enforce", learner, uri), uri);
            assertThrows(ForbiddenException.class, () -> sent("enforce", teacher, uri), uri);
            assertTrue(sent("log", learner, uri), uri);
            assertTrue(sent("off", learner, uri), uri);
            assertTrue(sent("enforce", null, uri), uri);
        }
    }

    /** A request with the rule for changes in {@code changes} and the other two in {@code mode}. */
    private boolean changes(String mode, String changes, String method, CustomUserDetails user, String path, String... params) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/admin-core-service" + path);
        request.setAttribute("user", user);
        request.addHeader("clientId", "a");
        for (int i = 0; i < params.length; i += 2) {
            request.addParameter(params[i], params[i + 1]);
        }
        CallerRouteRules rules = new CallerRouteRules(validator, records, guardians, mode);
        rules.setChangesMode(changes);
        return rules.preHandle(request, new MockHttpServletResponse(), new Object());
    }

    private static final List<String> CHANGED = List.of("/course/v1/add-course/a", "/course/v1/delete-courses",
            "/chapter/v1/delete-chapters", "/slide/v1/update-status", "/slide/quiz-slide/add-or-update",
            "/subject/v1/delete-subject", "/level/v1/update-level/x", "/sessions/v1/edit", "/scorm/v1/add-or-update",
            "/v1/payment-option", "/v1/payment-plan/markdown/apply", "/v1/enroll-invite/x/assign-cpo",
            "/v1/product-page/coupon/create", "/v1/course-catalogue/create", "/v1/learner-home/admin/draft",
            "/common/custom-fields/create", "/institute/v1/certificate/update-current-template",
            "/live-sessions/provider/meeting/recordings/sync", "/vimotion/v1/brand-kits/x",
            "/live-sessions/content/link", "/live-sessions/content/link/x/title", "/live-sessions/v1/create/step1",
            "/live-sessions/v1/create/step2", "/live-sessions/v1/create/bulk", "/live-sessions/v1/delete",
            "/live-sessions/v1/reschedule-date", "/live-sessions/v1/booking/create", "/booking/v1/create",
            "/booking/v1/reschedule", "/booking/v1/cancel", "/booking/v1/link-users", "/booking/v1/x/status");

    @Test
    void changesAreForStaffAndReadingIsLeftAlone() {
        for (String path : CHANGED) {
            for (String method : List.of("POST", "PUT", "PATCH", "DELETE")) {
                String what = method + " " + path;
                assertThrows(ForbiddenException.class, () -> changes("enforce", "enforce", method, learner, path), what);
                assertTrue(changes("enforce", "log", method, learner, path), what);
                assertTrue(changes("enforce", "off", method, learner, path), what);
                assertTrue(changes("enforce", "enforce", method, teacher, path), what);
                assertTrue(changes("enforce", "enforce", method, null, path), what);
            }
            for (String method : List.of("GET", "HEAD", "OPTIONS")) {
                assertTrue(changes("enforce", "enforce", method, learner, path), method + " " + path);
            }
        }
    }

    @Test
    void whatLearnersSendIsNoChange() {
        for (String path : List.of("/v1/enroll-invite/get-enroll-invite", "/v1/payment-option/get-payment-options",
                "/v1/payment-plan/markdown/lookup", "/subject/v1/subjects-by-ids",
                "/common/custom-fields/register-enroll-request", "/common/custom-fields/upload-file",
                "/learner-notes/v1/x", "/learner-review/v1/cards", "/discussion/learner/v1/posts",
                "/course-discussion/x", "/rating", "/learner/v1/get-dashboard-details", "/coursework/v1/x",
                "/system-files/v1/my-files", "/institute/v1/certificate/course/x",
                "/live-sessions/v1/payment/register-and-pay", "/live-sessions/v1/payment/status")) {
            assertTrue(changes("enforce", "enforce", "POST", learner, path), path);
        }
    }

    @Test
    void theInstituteAChangeNamesIsTheOneAskedAbout() {
        assertThrows(ForbiddenException.class,
                () -> changes("enforce", "enforce", "POST", teacher, "/chapter/v1/add-chapter", "instituteId", "b"));
        assertThrows(ForbiddenException.class,
                () -> changes("enforce", "enforce", "POST", teacher, "/chapter/v1/add-chapter", "institute_id", "b"));
        assertTrue(changes("enforce", "enforce", "POST", teacher, "/chapter/v1/add-chapter", "instituteId", "a"));
        when(validator.isPlatformSuperAdmin(learner)).thenReturn(true);
        assertTrue(changes("enforce", "enforce", "POST", learner, "/chapter/v1/add-chapter", "instituteId", "b"));
    }

    @Test
    void theRolesInASignedTokenCountForAChange() {
        String[][] cases = {
                {"a", "ADMIN", "passes"}, {"a", "STUDENT,TEACHER", "passes"}, {"a", "STUDENT", "refused"},
                {"a", "STUDENT,PARENT", "refused"}, {"b", "ADMIN", "refused"}};
        for (String[] one : cases) {
            String token = token(one[0], one[1].split(","));
            loaded(learner, one[1].split(","));
            assertEquals("passes".equals(one[2]), changePasses("Bearer " + token, "a"), one[0] + " " + one[1]);
            assertFalse(changePasses(token, "a"), "only as a bearer token");
            assertFalse(changePasses("Bearer x" + token, "a"), "a token that was not signed here");
        }
    }

    @Test
    void aRoleThatIsNoLongerHeldInTheSelectedInstituteDoesNotCount() {
        String token = "Bearer " + token("a", "TEACHER");
        for (String[] now : new String[][] {{}, {"STUDENT"}, {"ADMIN"}}) {
            loaded(learner, now);
            assertFalse(changePasses(token, "a"), "loaded for this request: " + Arrays.toString(now));
        }
        loaded(learner, " teacher ");
        assertTrue(changePasses(token, "a"));
        // The loaded roles say nothing about an institute that is not selected; the token does.
        loaded(learner);
        assertTrue(changePasses(token, "b", "instituteId", "a"));
        assertTrue(changePasses(token, null, "instituteId", "a"));
        assertTrue(changePasses(token, null));
        assertFalse(changePasses(token, "a", "instituteId", "b"));
    }

    @Test
    void aTokenThatAnswersSparesTheLookup() {
        loaded(learner, "TEACHER");
        assertTrue(changePasses("Bearer " + token("a", "TEACHER"), "a"));
        verify(validator, never()).isStaffOfInstitute(any(), any());
    }

    @Test
    void everyInstituteTheAddressNamesIsAskedAbout() {
        for (String[] named : new String[][] {{"instituteId", "a", "institute_id", "b"},
                {"instituteId", "b", "institute_id", "a"}, {"instituteId", "a", "instituteId", "b"}}) {
            assertThrows(ForbiddenException.class,
                    () -> changes("enforce", "enforce", "POST", teacher, "/chapter/v1/add-chapter", named), Arrays.toString(named));
            assertThrows(ForbiddenException.class, () -> passes("enforce", teacher, "/v1/telephony/numbers", named));
        }
        for (String[] named : new String[][] {{"instituteId", ""}, {"instituteId", " ", "institute_id", "a"},
                {"instituteId", "a", "institute_id", "a"}}) {
            assertTrue(changes("enforce", "enforce", "POST", teacher, "/chapter/v1/add-chapter", named), Arrays.toString(named));
        }
        // One in the path and one in a parameter.
        for (String[] two : new String[][] {{"a", "b"}, {"b", "a"}}) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/admin-core-service/course/v1/add-course/" + two[0]);
            request.setAttribute("user", teacher);
            request.addHeader("clientId", "a");
            request.addParameter("instituteId", two[1]);
            request.setAttribute(org.springframework.web.servlet.HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE,
                    Map.of("instituteId", two[0]));
            CallerRouteRules rules = new CallerRouteRules(validator, records, guardians, "enforce");
            rules.setChangesMode("enforce");
            assertThrows(ForbiddenException.class,
                    () -> rules.preHandle(request, new MockHttpServletResponse(), new Object()), Arrays.toString(two));
        }
    }

    private static String token(String institute, String... roles) {
        return Jwts.builder().setClaims(Map.of("authorities", Map.of(institute, Map.of("roles", List.of(roles)))))
                .signWith(JwtService.signingKey(), SignatureAlgorithm.HS256).compact();
    }

    /** The roles loaded for this request: those of the clientId institute. */
    private static void loaded(CustomUserDetails user, String... roles) {
        doReturn(Arrays.stream(roles).map(SimpleGrantedAuthority::new).toList()).when(user).getAuthorities();
    }

    private boolean changePasses(String authorization, String selected, String... params) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/admin-core-service/chapter/v1/add-chapter");
        request.setAttribute("user", learner);
        if (selected != null) {
            request.addHeader("clientId", selected);
        }
        request.addHeader("Authorization", authorization);
        for (int i = 0; i < params.length; i += 2) {
            request.addParameter(params[i], params[i + 1]);
        }
        CallerRouteRules rules = new CallerRouteRules(validator, records, guardians, "enforce");
        rules.setChangesMode("enforce");
        try {
            return rules.preHandle(request, new MockHttpServletResponse(), new Object());
        } catch (ForbiddenException refused) {
            return false;
        }
    }

    @Test
    void eachRuleFollowsItsOwnSwitch() {
        // The other two rules off: only changes are asked about, and a path that cannot be read is let through.
        assertThrows(ForbiddenException.class, () -> changes("off", "enforce", "POST", learner, "/course/v1/add-course/a"));
        assertTrue(changes("off", "enforce", "GET", learner, "/v1/telephony/numbers"));
        assertTrue(changes("off", "enforce", "POST", learner, "/v1/telephony/numbers"));
        assertTrue(changes("off", "enforce", "POST", learner, "/v1/telephony/%zz"));
        // Changes off or on log: the other two rules still answer.
        for (String changes : List.of("off", "log")) {
            assertThrows(ForbiddenException.class, () -> changes("enforce", changes, "POST", learner, "/v1/telephony/numbers"));
            assertTrue(changes("enforce", changes, "POST", learner, "/course/v1/add-course/a"));
        }
        assertTrue(changes("off", "off", "POST", learner, "/course/v1/add-course/a"));
        // Any other value is log.
        for (String value : new String[] {null, "", "true", "on"}) {
            assertTrue(changes("enforce", value, "POST", learner, "/course/v1/add-course/a"));
        }
        assertThrows(ForbiddenException.class,
                () -> changes("enforce", " Enforce ", "POST", learner, "/course/v1/add-course/a"));
    }

    @Test
    void aRefusedChangeIsOneLinePerCallerAndRoute() {
        Logger logger = (Logger) LoggerFactory.getLogger(CallerRouteRules.class);
        ch.qos.logback.classic.Level before = logger.getLevel();
        logger.setLevel(ch.qos.logback.classic.Level.INFO);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            CallerRouteRules rules = new CallerRouteRules(validator, records, guardians, "enforce");
            rules.setChangesMode("log");
            for (int i = 0; i < 3; i++) {
                MockHttpServletRequest request = new MockHttpServletRequest("DELETE", "/admin-core-service/course/v1/delete-courses");
                request.setAttribute("user", learner);
                request.addHeader("clientId", "a");
                assertTrue(rules.preHandle(request, new MockHttpServletResponse(), new Object()));
            }
            rules.setChangesMode("enforce");
            MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/admin-core-service/v1/payment-option");
            request.setAttribute("user", learner);
            request.addHeader("clientId", "a");
            ForbiddenException refusal = assertThrows(ForbiddenException.class,
                    () -> rules.preHandle(request, new MockHttpServletResponse(), new Object()));
            assertEquals("Only staff of this institute can do this", refusal.getMessage());
        } finally {
            logger.detachAppender(logs);
            logger.setLevel(before);
        }
        assertEquals(List.of("security.staff-changes.mode=log",
                "CALLER_RULE_WOULD_REFUSE rule=change route=DELETE:/course/v1/delete-courses user=learner institute=a selected=a",
                "security.staff-changes.mode=enforce",
                "CALLER_RULE_REFUSED rule=change route=PUT:/v1/payment-option user=learner institute=a selected=a"),
                logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
    }

    @Test
    void whereNoPatternNamesTheRouteItsPathIsLoggedAsOneLineOfText() {
        Logger logger = (Logger) LoggerFactory.getLogger(CallerRouteRules.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            assertThrows(ForbiddenException.class, () -> sent("enforce", learner, "/admin-core-service/v1/telephony/numbers"));
            // An escaped line break, tab, space or line separator is not written out as one.
            assertThrows(ForbiddenException.class, () -> sent("enforce", learner,
                    "/admin-core-service/v1/telephony/config/a%0Ab%0d%09c%20d%C2%85e%E2%80%A8f"));
        } finally {
            logger.detachAppender(logs);
        }
        assertEquals(List.of("CALLER_RULE_REFUSED rule=staff route=GET:/v1/telephony/numbers user=learner institute=a selected=a",
                "CALLER_RULE_REFUSED rule=staff route=GET:/v1/telephony/config/a_b_c_d_e_f user=learner institute=a selected=a"),
                logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
    }
}
