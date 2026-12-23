package vacademy.io.admin_core_service.core.security;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

import java.net.URI;
import java.util.List;
import java.util.Map;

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
                "/institute/v1/faculty/user-access", "/tag-management/institutes/a/tags")) {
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
        assertTrue(CallerRouteRules.staffIn(admin, "a"));
        assertTrue(CallerRouteRules.staffIn(admin, null));
        assertFalse(CallerRouteRules.staffIn(admin, "b"));
        assertFalse(CallerRouteRules.staffIn(Map.of("a", Map.of("roles", List.of("STUDENT", "PARENT"))), null));
        assertFalse(CallerRouteRules.staffIn(null, "a"));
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
        assertEquals(List.of("CALLER_RULE_REFUSED rule=staff route=GET:/v1/telephony/numbers user=learner institute=a",
                "CALLER_RULE_REFUSED rule=staff route=GET:/v1/telephony/config/a_b_c_d_e_f user=learner institute=a"),
                logs.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
    }
}
