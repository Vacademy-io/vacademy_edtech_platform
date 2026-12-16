package vacademy.io.admin_core_service.core.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import vacademy.io.common.auth.model.CustomUserDetails;
import vacademy.io.common.exceptions.ForbiddenException;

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
}
